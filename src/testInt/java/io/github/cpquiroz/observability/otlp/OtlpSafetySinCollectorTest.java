package io.github.cpquiroz.observability.otlp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Verifica que un Collector OTLP inaccesible no afecta al hilo de negocio. La aplicacion
 * arranca con el appender OTLP activo apuntando a un puerto donde nadie escucha; los logs
 * siguen apareciendo en consola y las operaciones normales no lanzan excepciones ni bloquean.
 */
@DisplayName("El pipeline OTLP no afecta al hilo de negocio cuando el Collector no esta disponible")
class OtlpSafetySinCollectorTest {

  private static final Logger LOG = LoggerFactory.getLogger(OtlpSafetySinCollectorTest.class);

  @Test
  @DisplayName("La app arranca y emite logs sin bloquear aunque el endpoint OTLP este muerto")
  void appArrancaYNoBloqueaSinCollector() {
    assertThatCode(
            () -> {
              try (ConfigurableApplicationContext ctx =
                  new SpringApplication(App.class)
                      .run(
                          "--spring.main.web-application-type=none",
                          "--spring.application.name=srv-safety-test",
                          "--management.otlp.tracing.endpoint=http://127.0.0.1:1/v1/traces",
                          "--management.otlp.metrics.export.url=http://127.0.0.1:1/v1/metrics",
                          "--management.otlp.logging.endpoint=http://127.0.0.1:1/v1/logs",
                          "--management.otlp.logging.export.enabled=true")) {
                assertThat(ctx.isRunning()).isTrue();
                emitirLogsBajoTimeout();
                // Una operacion instrumentada completa (logs + metrica + span) tampoco debe
                // bloquear ni lanzar con el Collector muerto.
                ctx.getBean(ServicioObservado.class).ejecutar();
              }
            })
        .doesNotThrowAnyException();
  }

  /**
   * Emite logs en el hilo actual y verifica que la emision total termina bajo un timeout
   * generoso. Si el appender bloqueara al productor por el Collector caido, este metodo
   * excederia el timeout y el test fallaria.
   */
  private static void emitirLogsBajoTimeout() {
    long inicioMs = System.currentTimeMillis();
    for (int i = 0; i < 50; i++) {
      LOG.info("Log de prueba nro {} con Collector muerto", i);
    }
    long duracionMs = System.currentTimeMillis() - inicioMs;
    assertThat(Duration.ofMillis(duracionMs))
        .as(
            "50 logs deben emitirse en menos de 5s aunque el Collector no responda; el productor no debe bloquear")
        .isLessThan(Duration.ofSeconds(5));
  }

  @SpringBootApplication
  static class App {

    @org.springframework.context.annotation.Bean
    ServicioObservado servicioObservado() {
      return new ServicioObservado();
    }
  }

  static class ServicioObservado {

    @io.github.cpquiroz.observability.aop.ObservedProcess(
        operacion = "OPERACION_SIN_COLLECTOR",
        idEvento = "EVENTO_SIN_COLLECTOR")
    public void ejecutar() {
      LOG.info("operacion instrumentada con Collector muerto");
    }
  }
}
