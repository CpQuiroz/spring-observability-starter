package io.github.cpquiroz.observability.otlp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Test end-to-end contra un OpenTelemetry Collector real corriendo en Podman. Verifica el
 * contrato completo del starter: los logs y las trazas de una operacion {@code @ObservedProcess}
 * llegan al Collector por OTLP, con la correlacion de negocio como atributo del log record.
 *
 * <p><b>Auto-skippable</b>: si Podman no esta disponible o su maquina no corre (CI sin
 * contenedores, laptop con WSL caido), el test se marca como saltado via
 * {@code Assumptions.assumeTrue} — nunca falla por infraestructura ausente.
 *
 * <p>El Collector se lanza con el debug exporter en verbosity detailed y la configuracion viaja
 * por variable de entorno ({@code --config=env:CONFIG}) para evitar montar volumenes, que en
 * Podman sobre Windows/WSL es fragil.
 */
@Tag("e2e")
@DisplayName("Las senales del starter llegan a un OpenTelemetry Collector real por OTLP")
class CollectorE2eTest {

  private static final Logger LOG = LoggerFactory.getLogger(CollectorE2eTest.class);

  private static final int PUERTO_HOST = 24318;
  private static final String IMAGEN = "docker.io/otel/opentelemetry-collector:latest";
  private static final String NOMBRE_CONTENEDOR = "plataforma-observability-e2e-collector";
  private static final String CONFIG_COLLECTOR =
      """
      receivers:
        otlp:
          protocols:
            http:
              endpoint: 0.0.0.0:4318
      exporters:
        debug:
          verbosity: detailed
      service:
        pipelines:
          logs:
            receivers: [otlp]
            exporters: [debug]
          traces:
            receivers: [otlp]
            exporters: [debug]
          metrics:
            receivers: [otlp]
            exporters: [debug]
      """;

  @Test
  @DisplayName("Una operación @ObservedProcess produce logs y trazas visibles en el Collector, con la correlación de negocio como atributo")
  void logsYTrazasLleganAlCollectorConCorrelacion() throws Exception {
    assumeTrue(podmanOperativo(), "Podman no disponible u operativo: test e2e saltado");
    ejecutarPodman(15, "rm", "-f", NOMBRE_CONTENEDOR);
    try {
      Resultado run =
          ejecutarPodman(
              300,
              "run",
              "-d",
              "--name",
              NOMBRE_CONTENEDOR,
              "-p",
              "127.0.0.1:" + PUERTO_HOST + ":4318",
              "-e",
              "CONFIG=" + CONFIG_COLLECTOR,
              IMAGEN,
              "--config=env:CONFIG");
      assumeTrue(run.exit() == 0, "No fue posible lanzar el Collector en Podman: " + run.salida());
      esperarPuerto(PUERTO_HOST, 60);

      String correlacion = "CORR-550e8400-e29b-41d4-a716-44665544e2e0";
      try (ConfigurableApplicationContext ctx =
          new SpringApplication(App.class)
              .run(
                  "--spring.main.web-application-type=none",
                  "--spring.application.name=srv-e2e-collector",
                  "--spring.profiles.active=qa",
                  "--management.otlp.tracing.endpoint=http://127.0.0.1:" + PUERTO_HOST + "/v1/traces",
                  "--management.otlp.metrics.export.url=http://127.0.0.1:" + PUERTO_HOST + "/v1/metrics",
                  "--management.otlp.metrics.export.step=2s",
                  "--management.otlp.logging.endpoint=http://127.0.0.1:" + PUERTO_HOST + "/v1/logs",
                  "--management.otlp.logging.export.enabled=true")) {
        try (var alcance =
            io.github.cpquiroz.observability.contexto.ContextoObservabilidad.abrir(
                java.util.Map.of("X-CORRELACION-ID", correlacion))) {
          ctx.getBean(ServicioObservado.class).ejecutar();
        }
        TimeUnit.SECONDS.sleep(3);
      }
      // El cierre del contexto apaga los providers OTel con flush de los batch processors.
      TimeUnit.SECONDS.sleep(2);

      String salidaCollector = ejecutarPodman(30, "logs", NOMBRE_CONTENEDOR).salida();
      java.nio.file.Files.writeString(
          java.nio.file.Path.of("build", "e2e-collector.log"), salidaCollector);

      assertThat(salidaCollector)
          .as("el log del aspecto llega al Collector")
          .contains("observed-process-end")
          .as("la correlacion de negocio viaja como atributo del log record")
          .contains(correlacion);
      assertThat(contieneTraceIdNoNulo(salidaCollector))
          .as("el log record llega vinculado a una traza (trace id de 32 hex no nulo)")
          .isTrue();
    } finally {
      ejecutarPodman(20, "rm", "-f", NOMBRE_CONTENEDOR);
    }
  }

  private static boolean podmanOperativo() {
    try {
      // 'podman info' exige daemon/maquina operativa, no solo el cliente instalado.
      return ejecutarPodman(20, "info", "--format", "{{.Host.Arch}}").exit() == 0;
    } catch (Exception error) {
      return false;
    }
  }

  private static Resultado ejecutarPodman(int timeoutSegundos, String... args)
      throws IOException, InterruptedException {
    String[] cmd = new String[args.length + 1];
    cmd[0] = "podman";
    System.arraycopy(args, 0, cmd, 1, args.length);
    Process proceso = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String salida;
    try (var stream = proceso.getInputStream()) {
      byte[] bytes = stream.readAllBytes();
      salida = new String(bytes, StandardCharsets.UTF_8);
    }
    boolean termino = proceso.waitFor(timeoutSegundos, TimeUnit.SECONDS);
    if (!termino) {
      proceso.destroyForcibly();
      return new Resultado(-1, salida);
    }
    return new Resultado(proceso.exitValue(), salida);
  }

  private static void esperarPuerto(int puerto, int timeoutSegundos) throws InterruptedException {
    long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSegundos);
    while (System.nanoTime() < limite) {
      try (Socket socket = new Socket()) {
        socket.connect(new InetSocketAddress("127.0.0.1", puerto), 1000);
        return;
      } catch (IOException reintentar) {
        TimeUnit.MILLISECONDS.sleep(500);
      }
    }
    assumeTrue(false, "El Collector no abrio el puerto " + puerto + " a tiempo");
  }

  /**
   * El debug exporter imprime el trace id de cada log record y span. Basta un token de 32 hex
   * distinto de cero para confirmar que el log quedo vinculado a una traza.
   */
  private static boolean contieneTraceIdNoNulo(String salida) {
    Matcher matcher = Pattern.compile("(?i)trace id\\s*:\\s*([0-9a-f]{32})").matcher(salida);
    while (matcher.find()) {
      if (!"00000000000000000000000000000000".equals(matcher.group(1))) {
        return true;
      }
    }
    return false;
  }

  private record Resultado(int exit, String salida) {}

  @SpringBootApplication
  static class App {

    @org.springframework.context.annotation.Bean
    ServicioObservado servicioObservado() {
      return new ServicioObservado();
    }
  }

  static class ServicioObservado {

    @io.github.cpquiroz.observability.aop.ObservedProcess(
        operacion = "OPERACION_E2E",
        idEvento = "EVENTO_E2E")
    public void ejecutar() {
      LOG.info("operacion e2e contra collector real");
    }
  }
}
