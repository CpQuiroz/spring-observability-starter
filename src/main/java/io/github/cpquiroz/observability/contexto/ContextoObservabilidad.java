package io.github.cpquiroz.observability.contexto;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.MDC;

/**
 * API estatica para escribir y leer el MDC de observabilidad. Es la puerta de entrada del starter
 * al {@link MDC} de SLF4J.
 *
 * <p>Uso tipico en codigo que necesita abrir un contexto acotado (por ejemplo, un consumidor de
 * mensajes o un job batch que no pasa por el filtro HTTP):
 *
 * <pre>{@code
 * try (var alcance = ContextoObservabilidad.abrir(Map.of(
 *         CampoObservabilidad.CORRELACION_ID, "CORR-...",
 *         CampoObservabilidad.ID_EVENTO, "MI_EVENTO"))) {
 *     casoDeUso.ejecutar();
 * }
 * }</pre>
 *
 * <p>El {@link AlcanceObservabilidad} devuelto restaura <b>solo las claves que este alcance
 * escribio</b> (recuperando el valor previo si existia, o removiendolas si no). Las claves que
 * otros componentes agreguen durante el alcance — {@code traceId}/{@code spanId} de Micrometer,
 * claves propias del consumer — no se tocan. Es obligatorio usarlo con
 * {@code try-with-resources}. En codigo de test, {@code MDC.clear()} en un {@code @AfterEach}
 * evita que un test contamine al siguiente.
 */
public final class ContextoObservabilidad {

  private ContextoObservabilidad() {}

  /**
   * Copia los atributos indicados al MDC y devuelve un {@link AlcanceObservabilidad} que al
   * cerrarse restaura unicamente esas claves a su estado previo. Los pares con clave o valor
   * nulo, o con valor en blanco, se ignoran silenciosamente.
   *
   * @param atributos mapa a escribir en el MDC. Puede ser null.
   * @return alcance para restaurar el MDC. Nunca es null.
   */
  public static AlcanceObservabilidad abrir(Map<String, String> atributos) {
    Map<String, String> valoresPrevios = new LinkedHashMap<>();
    if (atributos != null) {
      atributos.forEach(
          (clave, valor) -> {
            if (clave != null && valor != null && !valor.isBlank()) {
              valoresPrevios.put(clave, MDC.get(clave));
              MDC.put(clave, valor);
            }
          });
    }
    return () -> restaurar(valoresPrevios);
  }

  /**
   * Devuelve una copia inmutable del MDC actual, omitiendo entradas con valor null (el MDC de
   * Logback las permite). Si el MDC esta vacio, devuelve un mapa vacio en vez de null.
   */
  public static Map<String, String> actual() {
    Map<String, String> contexto = MDC.getCopyOfContextMap();
    if (contexto == null || contexto.isEmpty()) {
      return Map.of();
    }
    Map<String, String> copia = new LinkedHashMap<>();
    contexto.forEach(
        (clave, valor) -> {
          if (clave != null && valor != null) {
            copia.put(clave, valor);
          }
        });
    return Collections.unmodifiableMap(copia);
  }

  private static void restaurar(Map<String, String> valoresPrevios) {
    valoresPrevios.forEach(
        (clave, previo) -> {
          if (previo == null) {
            MDC.remove(clave);
          } else {
            MDC.put(clave, previo);
          }
        });
  }
}
