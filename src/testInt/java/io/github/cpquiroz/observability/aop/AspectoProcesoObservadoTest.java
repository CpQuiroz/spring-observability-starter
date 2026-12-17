package io.github.cpquiroz.observability.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.autoconfigure.AspectoObservabilidadAutoConfiguration;
import io.github.cpquiroz.observability.mascara.PII;
import io.github.cpquiroz.observability.autoconfigure.ObservabilidadWebAutoConfiguration;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

@DisplayName("AspectoProcesoObservado envuelve @ObservedProcess y arma el contexto de observación")
class AspectoProcesoObservadoTest {

  private final WebApplicationContextRunner runner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  JacksonAutoConfiguration.class,
                  io.github.cpquiroz.observability.autoconfigure.CabecerasAutoConfiguration.class,
                  ObservabilidadWebAutoConfiguration.class,
                  AspectoObservabilidadAutoConfiguration.class))
          .withUserConfiguration(Config.class)
          .withPropertyValues("plataforma.observabilidad.http.contexto-habilitado=false");

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Publica campos gobernados en MDC sin acuñar correlación: si ningún punto de entrada la generó, el campo no aparece")
  void generaContextoYResuelveCamposGobernados() {
    runner.run(
        context -> {
          Map<String, String> snapshot = context.getBean(Servicio.class).ejecutar("FINALIZADO");

          assertThat(snapshot)
              .containsEntry(CampoObservabilidad.ID_EVENTO, "PROCESO_EJECUTADO")
              .containsEntry("campoContexto", "FINALIZADO")
              .doesNotContainKey("X-ESTADO")
              .doesNotContainKey("datoNegocioPersonalizado")
              .doesNotContainKey(CampoObservabilidad.CORRELACION_ID);
          assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
        });
  }

  @Test
  @DisplayName("Conserva la correlación existente en el MDC en lugar de generar una nueva")
  void conservaCorrelacionRecibida() {
    runner.run(
        context -> {
          MDC.put(CampoObservabilidad.CORRELACION_ID, "CORR-existente");

          Map<String, String> snapshot = context.getBean(Servicio.class).ejecutar("EN_PROCESO");

          assertThat(snapshot)
              .containsEntry(CampoObservabilidad.CORRELACION_ID, "CORR-existente");
        });
  }

  @Test
  @DisplayName("Respeta el idEvento heredado del MDC y publica métrica taggeada por operación")
  void conservaEventoDistribuidoYUsaOperacionComoDimensionLocal() {
    runner.run(
        context -> {
          MDC.put(CampoObservabilidad.ID_EVENTO, "EVENTO_DISTRIBUIDO");

          Map<String, String> snapshot = context.getBean(Servicio.class).ejecutar("EN_PROCESO");

          assertThat(snapshot)
              .containsEntry(CampoObservabilidad.ID_EVENTO, "EVENTO_DISTRIBUIDO");
          assertThat(
                  context
                      .getBean(SimpleMeterRegistry.class)
                      .find("plataforma.observed.process")
                      .tag("operation", "PROCESAR")
                      .tag("outcome", "SUCCESS")
                      .timer())
              .isNotNull();
        });
  }

  @Test
  @DisplayName("Omite el log observed-process-start cuando la property lo deshabilita")
  void permiteDeshabilitarGlobalmenteElLogDeInicio() {
    Logger logger = (Logger) LoggerFactory.getLogger(Servicio.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      runner
          .withPropertyValues("plataforma.observabilidad.aspecto.log-start-habilitado=false")
          .run(context -> context.getBean(Servicio.class).ejecutar("FINALIZADO"));

      assertThat(appender.list)
          .extracting(ILoggingEvent::getFormattedMessage)
          .doesNotContain("observed-process-start")
          .contains("observed-process-end");
    } finally {
      logger.detachAppender(appender);
    }
  }

  @Test
  @DisplayName("Lanza IllegalStateException antes de ejecutar cuando un campo required es nulo")
  void fallaAntesDeEjecutarSiCampoRequeridoNoSeResuelve() {
    runner.run(
        context ->
            assertThatThrownBy(() -> context.getBean(Servicio.class).ejecutar(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("X-ESTADO"));
  }

  @Test
  @DisplayName("Rechaza @ObservedField con nombres reservados que exponen credenciales o cuerpos")
  void rechazaCamposQuePuedenExponerCredencialesOCuerpos() {
    runner.run(
        context ->
            assertThatThrownBy(() -> context.getBean(ServicioCampoRestringido.class).ejecutar())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no está permitido"));
  }

  @Test
  @DisplayName("Registra un timer plataforma.observed.process taggeado por operación para cada invocación")
  void registraMetricaDeBajaCardinalidadParaElProceso() {
    runner.run(
        context -> {
          context.getBean(Servicio.class).ejecutar("FINALIZADO");

          assertThat(
                  context
                      .getBean(SimpleMeterRegistry.class)
                      .find("plataforma.observed.process")
                      .tag("operation", "PROCESAR")
                      .timer())
              .isNotNull()
              .satisfies(timer -> assertThat(timer.count()).isEqualTo(1));
        });
  }

  @Test
  @DisplayName("Rechaza operaciones cuyo nombre no cumple el patrón UPPER_SNAKE_CASE")
  void rechazaEventoFueraDeUpperSnakeCase() {
    runner
        .withUserConfiguration(ConfigEventoInvalido.class)
        .run(
            context ->
                assertThatThrownBy(() -> context.getBean(ServicioEventoInvalido.class).ejecutar())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("no cumple el patron"));
  }

  @Test
  @DisplayName("Usa la key configurada cuando el consumer renombra la cabecera de correlación")
  void escribeCorrelacionEnLaKeyRenombradaCuandoElConsumerCambiaElNombre() {
    runner
        .withPropertyValues("plataforma.observabilidad.cabeceras.correlacion.nombre=X-REQUEST-ID")
        .run(
            context -> {
              MDC.put("X-REQUEST-ID", "CORR-desde-el-filtro");

              Map<String, String> snapshot = context.getBean(Servicio.class).ejecutar("FINALIZADO");

              assertThat(snapshot).containsEntry("X-REQUEST-ID", "CORR-desde-el-filtro");
              assertThat(snapshot).doesNotContainKey(CampoObservabilidad.CORRELACION_ID);
            });
  }

  @Test
  @DisplayName("Enmascara automáticamente el valor cuando la property de origen está anotada con @PII")
  void enmascaraAutoValoresDePropertiesAnotadasConPii() {
    runner
        .withUserConfiguration(ConfigServicioConPii.class)
        .run(
            context -> {
              Map<String, String> snapshot =
                  context.getBean(ServicioConPii.class).ejecutar(new SolicitudConPii("id-1", "Juan Perez"));

              assertThat(snapshot).doesNotContainEntry("nombreCliente", "Juan Perez");
            });
  }

  @Test
  @DisplayName("Rechaza @ObservedField cuyo nombre colisiona con una cabecera del catálogo")
  void rechazaObservedFieldConNombreDeCabeceraDelCatalogo() {
    runner
        .withUserConfiguration(ConfigServicioCatalogo.class)
        .run(
            context ->
                assertThatThrownBy(() -> context.getBean(ServicioCatalogo.class).ejecutar())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("catalogo"));
  }

  @Test
  @DisplayName("Emite campos de scope EVENT como KeyValuePairs del log y no los propaga al MDC")
  void agregaCamposDeEventoComoKeyValuePairsSinLlevarlosAlMdc() {
    Logger logger = (Logger) LoggerFactory.getLogger(Servicio.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      runner.run(context -> context.getBean(Servicio.class).ejecutar("FINALIZADO"));

      ILoggingEvent inicio =
          appender.list.stream()
              .filter(evento -> evento.getFormattedMessage().equals("observed-process-start"))
              .findFirst()
              .orElseThrow();

      assertThat(inicio.getKeyValuePairs())
          .extracting(par -> par.key)
          .contains(
              "operation", "method", "datoNegocioPersonalizado", "X-ESTADO")
          .doesNotContain(
              CampoObservabilidad.CORRELACION_ID, CampoObservabilidad.ID_EVENTO);
      assertThat(inicio.getMDCPropertyMap())
          .containsEntry("campoContexto", "FINALIZADO")
          .doesNotContainKeys("X-ESTADO", "datoNegocioPersonalizado");
    } finally {
      logger.detachAppender(appender);
    }
  }

  @Configuration
  @EnableAspectJAutoProxy(proxyTargetClass = true)
  static class Config {

    @Bean
    SimpleMeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }

    @Bean
    ObservationRegistry observationRegistry(
        SimpleMeterRegistry meterRegistry, HandlerLogsProcesoObservado handlerLogs) {
      ObservationRegistry registry = ObservationRegistry.create();
      registry
          .observationConfig()
          .observationHandler(new DefaultMeterObservationHandler(meterRegistry))
          .observationHandler(handlerLogs);
      return registry;
    }

    @Bean
    Servicio servicio() {
      return new Servicio();
    }

    @Bean
    ServicioCampoRestringido servicioCampoRestringido() {
      return new ServicioCampoRestringido();
    }
  }

  @Configuration
  static class ConfigEventoInvalido {

    @Bean
    ServicioEventoInvalido servicioEventoInvalido() {
      return new ServicioEventoInvalido();
    }
  }

  @Configuration
  static class ConfigServicioCatalogo {

    @Bean
    ServicioCatalogo servicioCatalogo() {
      return new ServicioCatalogo();
    }
  }

  @Configuration
  static class ConfigServicioConPii {

    @Bean
    ServicioConPii servicioConPii() {
      return new ServicioConPii();
    }
  }

  record SolicitudConPii(String id, @PII String nombre) {}

  static class ServicioConPii {

    @ObservedProcess(
        operacion = "PROCESAR_PII",
        idEvento = "PII_PROCESADO",
        fields = @ObservedField(name = "nombreCliente", expression = "#solicitud.nombre"))
    Map<String, String> ejecutar(SolicitudConPii solicitud) {
      Map<String, String> snapshot = MDC.getCopyOfContextMap();
      return snapshot == null ? Map.of() : new HashMap<>(snapshot);
    }
  }

  static class ServicioEventoInvalido {

    @ObservedProcess(operacion = "PROCESAR-CON-GUIONES")
    void ejecutar() {}
  }

  static class ServicioCatalogo {

    @ObservedProcess(
        operacion = "PROCESAR",
        idEvento = "PROCESO_EJECUTADO",
        fields =
            @ObservedField(
                name = CampoObservabilidad.CORRELACION_ID,
                expression = "'valor-manual'"))
    void ejecutar() {}
  }

  static class Servicio {

    @ObservedProcess(
        operacion = "PROCESAR",
        idEvento = "PROCESO_EJECUTADO",
        fields = {
          @ObservedField(
              name = "X-ESTADO",
              expression = "#estado",
              required = true),
          @ObservedField(
              name = "datoNegocioPersonalizado",
              expression = "#estado",
              required = true),
          @ObservedField(
              name = "campoContexto",
              expression = "#estado",
              scope = ObservedFieldScope.CONTEXT)
        })
    Map<String, String> ejecutar(String estado) {
      Map<String, String> snapshot = MDC.getCopyOfContextMap();
      return snapshot == null ? Map.of() : new HashMap<>(snapshot);
    }
  }

  static class ServicioCampoRestringido {

    @ObservedProcess(
        operacion = "PROCESAR_PAYLOAD",
        fields = @ObservedField(name = "payload", expression = "'contenido'"))
    void ejecutar() {}
  }
}
