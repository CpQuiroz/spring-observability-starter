package io.github.cpquiroz.observability.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.cpquiroz.observability.autoconfigure.AspectoObservabilidadAutoConfiguration;
import io.github.cpquiroz.observability.autoconfigure.CabecerasAutoConfiguration;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

/**
 * Cubre la semantica de eventos heredada de la libreria logged: toggles tri-estado por evento,
 * promocion a WARN por umbral de duracion y campos resueltos sobre {@code #result}.
 */
@DisplayName("El aspecto aplica la semántica de eventos de logged: tri-estado, umbral de lentitud y campos #result")
class AspectoSemanticaLoggedTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  CabecerasAutoConfiguration.class, AspectoObservabilidadAutoConfiguration.class))
          .withUserConfiguration(Config.class);

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("logStart=ON emite el start aunque la property global lo apague")
  void triEstadoOnGanaAlGlobalApagado() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () ->
                runner
                    .withPropertyValues("plataforma.observabilidad.aspecto.log-start-habilitado=false")
                    .run(context -> context.getBean(Servicio.class).conStartForzado()));

    assertThat(eventos)
        .extracting(ILoggingEvent::getFormattedMessage)
        .contains("observed-process-start");
  }

  @Test
  @DisplayName("logEnd=OFF silencia el fin de una operación puntual sin tocar las demás")
  void triEstadoOffSilenciaElFin() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () -> runner.run(context -> context.getBean(Servicio.class).sinLogDeFin()));

    assertThat(eventos)
        .extracting(ILoggingEvent::getFormattedMessage)
        .contains("observed-process-start")
        .doesNotContain("observed-process-end");
  }

  @Test
  @DisplayName("Promueve el fin a WARN con thresholdMs cuando la duración supera warnSobreMs")
  void promueveElFinAWarnCuandoSuperaElUmbral() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () -> runner.run(context -> context.getBean(Servicio.class).lento()));

    ILoggingEvent fin =
        eventos.stream()
            .filter(e -> e.getFormattedMessage().equals("observed-process-end"))
            .findFirst()
            .orElseThrow();
    assertThat(fin.getLevel()).isEqualTo(Level.WARN);
    assertThat(fin.getKeyValuePairs()).extracting(par -> par.key).contains("thresholdMs");
  }

  @Test
  @DisplayName("Mantiene el fin en INFO cuando la duración no supera warnSobreMs")
  void mantieneElFinEnInfoBajoElUmbral() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () -> runner.run(context -> context.getBean(Servicio.class).rapido()));

    ILoggingEvent fin =
        eventos.stream()
            .filter(e -> e.getFormattedMessage().equals("observed-process-end"))
            .findFirst()
            .orElseThrow();
    assertThat(fin.getLevel()).isEqualTo(Level.INFO);
    assertThat(fin.getKeyValuePairs()).extracting(par -> par.key).doesNotContain("thresholdMs");
  }

  @Test
  @DisplayName("Resuelve campos #result después de ejecutar y los emite solo en el fin")
  void resuelveCamposSobreElResultadoSoloEnElFin() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () -> runner.run(context -> context.getBean(Servicio.class).conResultado()));

    ILoggingEvent inicio =
        eventos.stream()
            .filter(e -> e.getFormattedMessage().equals("observed-process-start"))
            .findFirst()
            .orElseThrow();
    ILoggingEvent fin =
        eventos.stream()
            .filter(e -> e.getFormattedMessage().equals("observed-process-end"))
            .findFirst()
            .orElseThrow();

    assertThat(inicio.getKeyValuePairs()).extracting(par -> par.key).doesNotContain("estadoFinal");
    assertThat(fin.getKeyValuePairs())
        .filteredOn(par -> par.key.equals("estadoFinal"))
        .extracting(par -> String.valueOf(par.value))
        .containsExactly("FINALIZADO");
  }

  @Test
  @DisplayName("Rechaza un campo #result con scope CONTEXT al construir el plan")
  void rechazaCampoResultConScopeContext() {
    runner
        .withUserConfiguration(ConfigResultContexto.class)
        .run(
            context ->
                assertThatThrownBy(() -> context.getBean(ServicioResultContexto.class).ejecutar())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("#result")
                    .hasMessageContaining("CONTEXT"));
  }

  @Test
  @DisplayName("Nombra el span en minúsculas para que no salga letra por letra en el backend de trazas")
  void nombraElSpanEnMinusculas() {
    runner.run(
        context -> {
          CapturaNombres captura = context.getBean(CapturaNombres.class);

          context.getBean(Servicio.class).rapido();

          // Micrometer inserta un guion antes de cada mayuscula al derivar el nombre del span:
          // con la operacion cruda en UPPER_SNAKE_CASE el resultado seria ilegible
          // ("o-p-e-r-a-c-i-o-n_-r-a-p-i-d-a").
          assertThat(captura.nombres).contains("operacion_rapida");
        });
  }

  @Test
  @DisplayName("Un campo METRIC se agrega como tag de la métrica y también como keyValuePair del log")
  void campoMetricLlegaALaMetricaYAlLog() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () ->
                runner.run(
                    context -> {
                      context.getBean(Servicio.class).conTagDeMetrica("PROVEEDOR_A");

                      assertThat(
                              context
                                  .getBean(SimpleMeterRegistry.class)
                                  .find("plataforma.observed.process")
                                  .tag("institucion", "PROVEEDOR_A")
                                  .timer())
                          .as("el campo METRIC debe aparecer como tag de la métrica")
                          .isNotNull();
                    }));

    ILoggingEvent fin =
        eventos.stream()
            .filter(e -> e.getFormattedMessage().equals("observed-process-end"))
            .findFirst()
            .orElseThrow();
    assertThat(fin.getKeyValuePairs()).extracting(par -> par.key).contains("institucion");
  }

  @Test
  @DisplayName("Un campo METRIC sobre #result etiqueta la métrica con el estado final")
  void campoMetricSobreResultadoEtiquetaLaMetrica() {
    runner.run(
        context -> {
          context.getBean(Servicio.class).conEstadoFinalEnMetrica();

          assertThat(
                  context
                      .getBean(SimpleMeterRegistry.class)
                      .find("plataforma.observed.process")
                      .tag("estado", "RECHAZADO")
                      .timer())
              .isNotNull();
        });
  }

  @Test
  @DisplayName("Un campo CONTEXT es aditivo: aparece en el MDC y también como keyValuePair del log")
  void campoContextEsAditivo() {
    List<ILoggingEvent> eventos =
        capturar(
            Servicio.class,
            () -> runner.run(context -> context.getBean(Servicio.class).conContexto("lote-9")));

    ILoggingEvent inicio =
        eventos.stream()
            .filter(e -> e.getFormattedMessage().equals("observed-process-start"))
            .findFirst()
            .orElseThrow();
    assertThat(inicio.getMDCPropertyMap()).containsEntry("loteActual", "lote-9");
    assertThat(inicio.getKeyValuePairs()).extracting(par -> par.key).contains("loteActual");
  }

  private static List<ILoggingEvent> capturar(Class<?> claseLogger, Runnable accion) {
    Logger logger = (Logger) LoggerFactory.getLogger(claseLogger);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      accion.run();
      return List.copyOf(appender.list);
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
    CapturaNombres capturaNombres() {
      return new CapturaNombres();
    }

    @Bean
    ObservationRegistry observationRegistry(
        HandlerLogsProcesoObservado handlerLogs,
        SimpleMeterRegistry meterRegistry,
        CapturaNombres captura) {
      ObservationRegistry registry = ObservationRegistry.create();
      registry
          .observationConfig()
          .observationHandler(new DefaultMeterObservationHandler(meterRegistry))
          .observationHandler(captura)
          .observationHandler(handlerLogs);
      return registry;
    }

    @Bean
    Servicio servicio() {
      return new Servicio();
    }
  }

  @Configuration
  static class ConfigResultContexto {

    @Bean
    ServicioResultContexto servicioResultContexto() {
      return new ServicioResultContexto();
    }
  }

  static class Servicio {

    @ObservedProcess(operacion = "CON_START_FORZADO", logStart = ToggleLog.ON)
    public void conStartForzado() {}

    @ObservedProcess(operacion = "SIN_LOG_DE_FIN", logEnd = ToggleLog.OFF)
    public void sinLogDeFin() {}

    @ObservedProcess(operacion = "OPERACION_LENTA", warnSobreMs = 5)
    public void lento() throws InterruptedException {
      Thread.sleep(30);
    }

    @ObservedProcess(operacion = "OPERACION_RAPIDA", warnSobreMs = 60_000)
    public void rapido() {}

    @ObservedProcess(
        operacion = "CON_RESULTADO",
        fields = @ObservedField(name = "estadoFinal", expression = "#result.estado"))
    public Resultado conResultado() {
      return new Resultado("FINALIZADO");
    }

    @ObservedProcess(
        operacion = "CON_CONTEXTO",
        fields =
            @ObservedField(
                name = "loteActual",
                expression = "#lote",
                scope = ObservedFieldScope.CONTEXT))
    public void conContexto(String lote) {}

    @ObservedProcess(
        operacion = "CON_TAG_DE_METRICA",
        fields =
            @ObservedField(
                name = "institucion",
                expression = "#institucion",
                scope = ObservedFieldScope.METRIC))
    public void conTagDeMetrica(String institucion) {}

    @ObservedProcess(
        operacion = "CON_ESTADO_EN_METRICA",
        fields =
            @ObservedField(
                name = "estado",
                expression = "#result.estado",
                scope = ObservedFieldScope.METRIC))
    public Resultado conEstadoFinalEnMetrica() {
      return new Resultado("RECHAZADO");
    }
  }

  static class ServicioResultContexto {

    @ObservedProcess(
        operacion = "RESULT_EN_CONTEXTO",
        fields =
            @ObservedField(
                name = "campoInvalido",
                expression = "#result.estado",
                scope = ObservedFieldScope.CONTEXT))
    public Resultado ejecutar() {
      return new Resultado("FINALIZADO");
    }
  }

  record Resultado(String estado) {}

  /** Handler de prueba que anota el contextual name — el nombre que termina siendo el span. */
  static class CapturaNombres
      implements io.micrometer.observation.ObservationHandler<io.micrometer.observation.Observation.Context> {

    final List<String> nombres = new java.util.concurrent.CopyOnWriteArrayList<>();

    @Override
    public void onStart(io.micrometer.observation.Observation.Context context) {
      if (context.getContextualName() != null) {
        nombres.add(context.getContextualName());
      }
    }

    @Override
    public boolean supportsContext(io.micrometer.observation.Observation.Context context) {
      return true;
    }
  }
}
