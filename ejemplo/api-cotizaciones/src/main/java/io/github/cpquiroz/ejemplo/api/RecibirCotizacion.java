package io.github.cpquiroz.ejemplo.api;

import io.github.cpquiroz.observability.aop.ObservedField;
import io.github.cpquiroz.observability.aop.ObservedFieldScope;
import io.github.cpquiroz.observability.aop.ObservedProcess;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Caso de uso del borde. Concentra todo lo que este ejemplo quiere ensenar sobre
 * instrumentacion declarativa.
 *
 * <p>Las cuatro decisiones que muestra la anotacion:
 *
 * <ol>
 *   <li>{@code institucion} con {@code scope = METRIC}: valores acotados (ENTIDAD-A, ENTIDAD-B, ENTIDAD-C),
 *       asi que ademas del log va como tag de la metrica y atributo del span. Permite
 *       preguntar "cuantas cotizaciones por institucion" sin contar lineas de log.
 *   <li>{@code rutCliente} sin nada especial: la property del DTO esta anotada con
 *       {@code @PII}, asi que el aspecto lo enmascara solo. Nunca llega crudo a ningun lado.
 *   <li>{@code folio} en el scope default (EVENT): es un identificador, va al log donde se
 *       puede buscar, y jamas a una metrica donde reventaria la cardinalidad.
 *   <li>{@code estadoFinal} sobre {@code #result}: se resuelve despues de ejecutar y aparece
 *       en {@code observed-process-end}. Es lo que evita tener que emitir el estado a mano
 *       con {@code addKeyValue} en el cuerpo del metodo.
 * </ol>
 */
@Service
public class RecibirCotizacion {

  private static final Logger log = LoggerFactory.getLogger(RecibirCotizacion.class);

  private final ClienteProcesos clienteProcesos;
  private final Counter recibidas;
  private final DistributionSummary montos;

  public RecibirCotizacion(ClienteProcesos clienteProcesos, MeterRegistry registry) {
    this.clienteProcesos = clienteProcesos;
    // Metricas custom con Micrometer directo: el starter no envuelve esta API, solo deja el
    // registry configurado y exportando por OTLP.
    this.recibidas =
        Counter.builder("plataforma.cotizaciones.recibidas")
            .description("Cotizaciones aceptadas por el borde HTTP")
            .register(registry);
    this.montos =
        DistributionSummary.builder("plataforma.cotizaciones.monto")
            .description("Monto imponible declarado en cada cotizacion")
            .baseUnit("pesos")
            .register(registry);
  }

  @ObservedProcess(
      operacion = "RECIBIR_COTIZACION",
      idEvento = "COTIZACION_RECIBIDA",
      fields = {
        @ObservedField(
            name = "institucion",
            expression = "#request.institucion",
            scope = ObservedFieldScope.METRIC),
        @ObservedField(name = "rutCliente", expression = "#request.rutCliente"),
        @ObservedField(name = "folio", expression = "#request.folio"),
        @ObservedField(
            name = "estadoFinal",
            expression = "#result.estado",
            scope = ObservedFieldScope.METRIC)
      })
  public CotizacionAceptada ejecutar(CotizacionRequest request) {
    log.info("Validando la cotizacion del folio {}", request.folio());

    recibidas.increment();
    montos.record(request.montoImponible());

    // La llamada saliente lleva X-CORRELACION-ID y X-ID-EVENTO sin que el codigo los toque:
    // el interceptor Feign del starter los lee del MDC y los agrega a la request.
    RegistroProcesoRespuesta respuesta =
        clienteProcesos.registrar(
            new RegistroProcesoRequest(
                request.folio(), request.institucion(), request.montoImponible(),
                request.escenario()));

    log.info("Proceso {} registrado por srv-procesos", respuesta.idProceso());
    return new CotizacionAceptada(request.folio(), respuesta.idProceso(), respuesta.estado());
  }
}
