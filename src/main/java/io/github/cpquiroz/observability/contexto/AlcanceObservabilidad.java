package io.github.cpquiroz.observability.contexto;

/**
 * Alcance retornado por {@link ContextoObservabilidad#abrir(java.util.Map)}. Al cerrarse restaura
 * el estado del MDC previo a la apertura.
 *
 * <p>Es {@link AutoCloseable} sin excepciones checked para permitir el uso con
 * {@code try-with-resources} sin manejo especial.
 */
@FunctionalInterface
public interface AlcanceObservabilidad extends AutoCloseable {

  @Override
  void close();
}
