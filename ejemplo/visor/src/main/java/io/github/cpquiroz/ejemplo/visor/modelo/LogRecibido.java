package io.github.cpquiroz.ejemplo.visor.modelo;

import java.util.Map;

/**
 * Un log record tal como llego por OTLP.
 *
 * <p>Los atributos incluyen tanto las claves del MDC (que el appender captura con
 * {@code captureMdcAttributes=*}) como los keyValuePairs de la API fluida de SLF4J — que es
 * como viajan los campos de {@code observed-process-*}.
 */
public record LogRecibido(
    String traceId,
    String spanId,
    String servicio,
    String severidad,
    String mensaje,
    long timestampNanos,
    Map<String, String> atributos) {

  /** El identificador funcional que el starter pone en el MDC en el borde de entrada. */
  public String correlacion() {
    return atributos.getOrDefault("X-CORRELACION-ID", "");
  }

  public boolean esDelAspecto() {
    return mensaje != null && mensaje.startsWith("observed-process-");
  }
}
