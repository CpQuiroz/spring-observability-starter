package io.github.cpquiroz.observability.aop;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marca un metodo como proceso observable. El {@link AspectoProcesoObservado} envuelve la
 * ejecucion y produce:
 *
 * <ul>
 *   <li>Logs estructurados {@code observed-process-start}, {@code observed-process-end},
 *       {@code observed-process-error} con la operacion, el nombre del metodo, la duracion en
 *       milisegundos y los {@link ObservedField} declarados.
 *   <li>Una observacion Micrometer llamada {@code plataforma.observed.process} con los tags
 *       {@code operation} y {@code outcome=SUCCESS|ERROR}. Los handlers registrados en el
 *       {@code ObservationRegistry} producen la metrica de duracion y el span OpenTelemetry.
 *   <li>Escritura de {@code X-CORRELACION-ID} y {@code X-ID-EVENTO} al MDC durante la ejecucion.
 *       La correlacion se autogenera con formato {@code CORR-<UUID>} cuando no existe en el MDC
 *       actual. Un {@code X-ID-EVENTO} recibido por HTTP o mensajeria nunca se sobrescribe.
 * </ul>
 *
 * <p>Ejemplo:
 *
 * <pre>{@code
 * @ObservedProcess(
 *     operacion = "CREAR_PROCESO",
 *     idEvento = "PROCESO_CREADO",
 *     fields = {
 *         @ObservedField(name = "X-ID-PROCESO-PLATAFORMA", expression = "#request.id", required = true),
 *         @ObservedField(name = "tipo", expression = "#request.tipo")
 *     })
 * public Resultado crear(CrearRequest request) { ... }
 * }</pre>
 *
 * <p>La anotacion solo funciona si Spring AOP proxya la clase y el metodo es publico. Llamadas a
 * {@code this.metodo()} desde otro metodo de la misma clase no disparan el aspecto.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ObservedProcess {

  /**
   * Nombre estable de la operacion. Aparece como tag {@code operation} en metricas y spans, y
   * como campo {@code operation} en cada log emitido por el aspecto. Debe ser una constante del
   * dominio (por ejemplo {@code "CREAR_PROCESO"}), no un valor calculado en runtime.
   */
  String operacion();

  /**
   * Nombre del evento de negocio. Se escribe al MDC bajo la key configurada por
   * {@code plataforma.observabilidad.cabeceras.evento.nombre} (por defecto {@code X-ID-EVENTO}) y
   * respeta el patron declarado ahi (por defecto {@code UPPER_SNAKE_CASE}).
   *
   * <p>Si el metodo se ejecuta dentro de un contexto que ya tiene un valor para esa cabecera
   * (por ejemplo, un request HTTP con {@code X-ID-EVENTO} o un mensaje con el atributo), el
   * aspecto conserva el valor recibido y no lo sobrescribe. Si se omite, se usa
   * {@link #operacion()} como respaldo local.
   */
  String idEvento() default "";

  /**
   * Campos contextuales que el aspecto resuelve con SpEL sobre los argumentos del metodo. Cada
   * uno se agrega a los logs del aspecto y, si su {@link ObservedField#scope()} es
   * {@link ObservedFieldScope#CONTEXT}, tambien al MDC durante la ejecucion.
   */
  ObservedField[] fields() default {};

  /**
   * Control del log {@code observed-process-start}. Con {@link ToggleLog#DEFAULT} hereda la
   * property global {@code plataforma.observabilidad.aspecto.log-start-habilitado}; {@link ToggleLog#ON}
   * y {@link ToggleLog#OFF} la sobreescriben en ambas direcciones.
   *
   * <p>Util para reducir volumen en operaciones frecuentes (OFF local) o para conservar el
   * start de una operacion critica cuando el global esta apagado (ON local).
   */
  ToggleLog logStart() default ToggleLog.DEFAULT;

  /**
   * Control del log {@code observed-process-end}. {@link ToggleLog#DEFAULT} equivale a
   * encendido: el fin de la operacion es la evidencia principal y no tiene apagado global —
   * solo un {@link ToggleLog#OFF} explicito por operacion lo silencia.
   */
  ToggleLog logEnd() default ToggleLog.DEFAULT;

  /**
   * Control del log {@code observed-process-error}. {@link ToggleLog#DEFAULT} equivale a
   * encendido. Apagarlo no suprime la excepcion ni el tag {@code outcome=ERROR} de la metrica,
   * solo el log del aspecto.
   */
  ToggleLog logError() default ToggleLog.DEFAULT;

  /**
   * Umbral de lentitud en milisegundos. Cuando la duracion del metodo lo supera, el log
   * {@code observed-process-end} se promueve de INFO a WARN y agrega el par
   * {@code thresholdMs}. Con el valor default {@code -1} no hay promocion. Semantica heredada
   * de {@code warnIfOverMs} de la libreria {@code logged}; es la senal "latencia sospechosa =
   * WARN" del estandar corporativo, sin codigo en el consumer.
   */
  long warnSobreMs() default -1;
}
