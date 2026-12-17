package io.github.cpquiroz.ejemplo.visor.modelo;

import java.util.Map;

/**
 * Un span tal como llego por OTLP.
 *
 * @param servicio valor del resource attribute {@code service.name}.
 * @param inicioNanos y {@code finNanos} en epoch nanos: el visor los usa para dibujar la
 *     barra del waterfall relativa al inicio de la traza.
 */
public record SpanRecibido(
    String traceId,
    String spanId,
    String parentSpanId,
    String nombre,
    String servicio,
    long inicioNanos,
    long finNanos,
    boolean conError,
    Map<String, String> atributos) {

  public long duracionMs() {
    return Math.max(0, (finNanos - inicioNanos) / 1_000_000);
  }

  public boolean esRaiz() {
    return parentSpanId == null || parentSpanId.isBlank();
  }
}
