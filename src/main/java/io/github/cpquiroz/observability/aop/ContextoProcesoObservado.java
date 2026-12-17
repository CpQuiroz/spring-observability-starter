package io.github.cpquiroz.observability.aop;

import io.micrometer.observation.Observation;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link Observation.Context} custom que lleva la clase del metodo interceptado, el nombre del
 * metodo, la operacion configurada, los toggles efectivos de eventos de log y los atributos
 * resueltos por {@link ResolvedorAtributos}.
 *
 * <p>El {@link HandlerLogsProcesoObservado} lee estos valores para:
 *
 * <ul>
 *   <li>Emitir el log bajo {@code LoggerFactory.getLogger(claseInterceptada)} — el evento
 *       aparece bajo el logger de la clase de negocio real, no bajo el logger del handler.
 *   <li>Incluir la duracion calculada desde {@link #inicioNanos()} y promover el fin a WARN
 *       cuando supera {@link #warnSobreMs()}.
 *   <li>Adjuntar los atributos de evento como {@code keyValuePairs} del log — incluidos los
 *       campos {@code #result} que el aspecto agrega despues de ejecutar el metodo via
 *       {@link #agregarAtributosEvento(Map)}.
 * </ul>
 *
 * <p>La clase interceptada no se expone como {@code lowCardinalityKeyValue} para evitar
 * cardinalidad no acotada en las metricas.
 */
public final class ContextoProcesoObservado extends Observation.Context {

  private final Class<?> claseInterceptada;
  private final String metodo;
  private final String operacion;
  private final boolean logStart;
  private final boolean logEnd;
  private final boolean logError;
  private final long warnSobreMs;
  private final Map<String, String> atributosEvento;
  private final long inicioNanos;

  public ContextoProcesoObservado(
      Class<?> claseInterceptada,
      String metodo,
      String operacion,
      boolean logStart,
      boolean logEnd,
      boolean logError,
      long warnSobreMs,
      Map<String, String> atributosEvento) {
    this.claseInterceptada = claseInterceptada;
    this.metodo = metodo;
    this.operacion = operacion;
    this.logStart = logStart;
    this.logEnd = logEnd;
    this.logError = logError;
    this.warnSobreMs = warnSobreMs;
    this.atributosEvento = new LinkedHashMap<>(atributosEvento);
    this.inicioNanos = System.nanoTime();
  }

  public Class<?> claseInterceptada() {
    return claseInterceptada;
  }

  public String metodo() {
    return metodo;
  }

  public String operacion() {
    return operacion;
  }

  public boolean logStart() {
    return logStart;
  }

  public boolean logEnd() {
    return logEnd;
  }

  public boolean logError() {
    return logError;
  }

  /** Umbral de promocion a WARN del evento de fin, en milisegundos. {@code -1} = apagado. */
  public long warnSobreMs() {
    return warnSobreMs;
  }

  public Map<String, String> atributosEvento() {
    return Collections.unmodifiableMap(atributosEvento);
  }

  /**
   * Agrega atributos resueltos despues de ejecutar el metodo (campos {@code #result}). Lo
   * invoca el aspecto en el mismo hilo, antes de {@code observation.stop()}.
   */
  public void agregarAtributosEvento(Map<String, String> adicionales) {
    atributosEvento.putAll(adicionales);
  }

  public long inicioNanos() {
    return inicioNanos;
  }
}
