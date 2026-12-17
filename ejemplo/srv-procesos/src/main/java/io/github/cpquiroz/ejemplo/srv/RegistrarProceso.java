package io.github.cpquiroz.ejemplo.srv;

import io.github.cpquiroz.observability.aop.ObservedField;
import io.github.cpquiroz.observability.aop.ObservedFieldScope;
import io.github.cpquiroz.observability.aop.ObservedProcess;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Caso de uso del servicio interno. Muestra dos cosas que el borde no:
 *
 * <ol>
 *   <li>{@code warnSobreMs}: cuando el proceso tarda mas del umbral declarado, el evento de
 *       fin sale en WARN con el par {@code thresholdMs}. Es la senal "latencia sospechosa"
 *       sin escribir un solo if en el codigo de negocio.
 *   <li>El escenario de error: la excepcion se propaga tal cual, y el handler emite
 *       {@code observed-process-error} con el origen apuntando a la linea real de esta clase.
 * </ol>
 */
@Service
public class RegistrarProceso {

  private static final Logger log = LoggerFactory.getLogger(RegistrarProceso.class);

  private final MeterRegistry registry;
  private final Counter registrados;

  public RegistrarProceso(MeterRegistry registry) {
    this.registry = registry;
    this.registrados =
        Counter.builder("plataforma.procesos.registrados")
            .description("Procesos de negocio registrados")
            .register(registry);
  }

  @ObservedProcess(
      operacion = "REGISTRAR_PROCESO",
      idEvento = "PROCESO_REGISTRADO",
      // Umbral de lentitud: por encima de 300 ms el fin se promueve a WARN.
      warnSobreMs = 300,
      fields = {
        @ObservedField(
            name = "institucion",
            expression = "#request.institucion",
            scope = ObservedFieldScope.METRIC),
        @ObservedField(name = "folio", expression = "#request.folio"),
        @ObservedField(
            name = "estado",
            expression = "#result.estado",
            scope = ObservedFieldScope.METRIC)
      })
  public ProcesoRegistrado ejecutar(RegistroRequest request) {
    log.info("Registrando proceso del folio {}", request.folio());

    validar(request);
    simularTrabajo(request.escenario());

    registrados.increment();
    if ("cardinalidad".equals(request.escenario())) {
      demostrarGuardrailDeCardinalidad(request.folio());
    }

    String idProceso = "PROC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    log.info("Proceso {} persistido en la capa de seguimiento", idProceso);
    return new ProcesoRegistrado(idProceso, "FINALIZADO");
  }

  /** Escenario 'error': la excepcion nace aqui y el handler reporta esta linea como origen. */
  private void validar(RegistroRequest request) {
    if ("error".equals(request.escenario())) {
      throw new ProcesoRechazadoException(
          "El folio " + request.folio() + " ya fue procesado en un periodo anterior");
    }
  }

  /** Escenario 'lento': supera el warnSobreMs declarado en la anotacion. */
  private void simularTrabajo(String escenario) {
    long demoraMs =
        "lento".equals(escenario)
            ? ThreadLocalRandom.current().nextLong(450, 700)
            : ThreadLocalRandom.current().nextLong(20, 90);
    try {
      Thread.sleep(demoraMs);
    } catch (InterruptedException interrumpido) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Escenario 'cardinalidad': intento deliberado de usar un identificador como tag de
   * metrica. El {@code MeterFilter} del starter lo remueve y emite un WARN al arrancar la
   * serie. Sin ese guardrail, cada folio distinto crearia una serie temporal nueva.
   */
  private void demostrarGuardrailDeCardinalidad(String folio) {
    registry.counter("plataforma.procesos.por.folio", "idOperacion", folio).increment();
    log.warn(
        "Se intento registrar una metrica con el folio como tag. Revisa el log del arranque de"
            + " la serie: el guardrail de cardinalidad removio el tag.");
  }
}
