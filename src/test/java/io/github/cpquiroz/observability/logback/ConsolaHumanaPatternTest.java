package io.github.cpquiroz.observability.logback;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/**
 * Verifica que el pattern de la consola humana renderiza los keyValuePairs de la API fluida de
 * SLF4J (los campos del handler de {@code @ObservedProcess}). El evento se emite por la API
 * real de SLF4J y se renderiza con {@link PatternLayout}, cubriendo el camino completo
 * evento → layout.
 */
@DisplayName("El pattern de la consola humana renderiza los keyValuePairs de los logs del aspecto")
class ConsolaHumanaPatternTest {

  /** Mismo pattern que logback-plataforma-consola-humana.xml, sin los marcadores %clr de color. */
  private static final String PATTERN_CONSOLA =
      "%d{HH:mm:ss.SSS} %-5level [%X{X-CORRELACION-ID:-}] %logger{36} - %msg %kvp%n%throwable";

  private final LoggerContext contexto = new LoggerContext();

  @AfterEach
  void limpiar() {
    contexto.stop();
    MDC.clear();
  }

  @Test
  @DisplayName("Una línea con addKeyValue muestra mensaje, correlación del MDC y los pares clave-valor")
  void renderizaKeyValuePairsYCorrelacion() {
    ListAppender<ILoggingEvent> captura = capturarEventos();
    MDC.put("X-CORRELACION-ID", "CORR-550e8400-e29b-41d4-a716-446655440000");

    logger()
        .atInfo()
        .addKeyValue("operation", "ENVIAR_NOTIFICACION")
        .addKeyValue("durationMs", 142L)
        .log("observed-process-end");

    String linea = renderizar(captura.list.get(0));
    assertThat(linea)
        .contains("[CORR-550e8400-e29b-41d4-a716-446655440000]")
        .contains("observed-process-end")
        .contains("operation=\"ENVIAR_NOTIFICACION\"")
        .contains("durationMs=\"142\"");
  }

  @Test
  @DisplayName("Una línea sin keyValuePairs ni correlación se renderiza con el placeholder vacío del MDC")
  void renderizaSinKvpNiCorrelacion() {
    ListAppender<ILoggingEvent> captura = capturarEventos();

    logger().info("arrancando el servicio");

    String linea = renderizar(captura.list.get(0));
    assertThat(linea).contains("[] ").contains("arrancando el servicio");
  }

  private Logger logger() {
    return contexto.getLogger("com.ejemplo.notificaciones.EnviarNotificacion");
  }

  private ListAppender<ILoggingEvent> capturarEventos() {
    // Un LoggerContext aislado no trae MDCAdapter (logback 1.5+): se conecta el global de
    // SLF4J para que los eventos capturen lo que el test escribe con MDC.put(...).
    contexto.setMDCAdapter(MDC.getMDCAdapter());
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.setContext(contexto);
    appender.start();
    Logger log = logger();
    log.setLevel(Level.INFO);
    log.addAppender(appender);
    return appender;
  }

  private String renderizar(ILoggingEvent evento) {
    PatternLayout layout = new PatternLayout();
    layout.setContext(contexto);
    layout.setPattern(PATTERN_CONSOLA);
    layout.start();
    assertThat(layout.isStarted()).as("el pattern debe compilar (incluye %%kvp)").isTrue();
    return layout.doLayout(evento);
  }
}
