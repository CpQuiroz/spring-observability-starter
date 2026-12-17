package io.github.cpquiroz.observability.aop;

/**
 * Determina los destinos a los que el aspecto envia un {@link ObservedField}.
 *
 * <p>Todos los scopes son <b>aditivos sobre el log</b>: el campo siempre aparece como
 * keyValuePair de los eventos {@code observed-process-*}. Lo que cambia es el destino extra.
 *
 * <p>El default es {@link #EVENT}: los datos de negocio deberian aparecer solo en el evento
 * puntual. Los otros dos scopes tienen costo y hay que usarlos con criterio — cada campo
 * {@link #CONTEXT} contamina todos los logs emitidos durante el metodo, y cada valor distinto
 * de un campo {@link #METRIC} crea una serie temporal nueva en el backend de metricas.
 */
public enum ObservedFieldScope {
  /** Solo a los logs start, end y error emitidos por el aspecto. */
  EVENT,

  /** Al MDC durante la ejecucion del metodo (y al log). Se restaura al terminar. */
  CONTEXT,

  /**
   * Como tag de la metrica {@code plataforma.observed.process} y atributo del span (y al log). El
   * valor debe ser de <b>baja cardinalidad</b>: un conjunto cerrado y pequeno de valores
   * posibles, como un enum de tipo de proceso o de institucion. Jamas un identificador.
   */
  METRIC
}
