package io.github.cpquiroz.observability.aop;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Campo estructurado adjunto a un {@link ObservedProcess}. El aspecto resuelve
 * {@link #expression()} con SpEL sobre los argumentos del metodo y lo incluye en los logs
 * emitidos ({@code observed-process-start/end/error}).
 *
 * <p>Ejemplos de expresion:
 *
 * <pre>{@code
 * @ObservedField(name = "id", expression = "#request.id")
 * @ObservedField(name = "tipo", expression = "#request.tipo.name()")
 * @ObservedField(name = "total", expression = "#items.size()")
 * }</pre>
 *
 * <p>El nombre del campo no puede coincidir con una cabecera del catalogo (core o adicional).
 * Las cabeceras del catalogo las administra el filtro HTTP, el propagador de mensajeria o el
 * aspecto mismo, no {@link ObservedField}.
 */
@Documented
@Target({})
@Retention(RetentionPolicy.RUNTIME)
public @interface ObservedField {

  /**
   * Nombre del campo. Aparece como key en el keyValuePair del log y, si el scope es
   * {@link ObservedFieldScope#CONTEXT}, tambien como key en el MDC.
   */
  String name();

  /**
   * Expresion SpEL evaluada sobre los argumentos del metodo. Las variables disponibles son los
   * parametros del metodo por nombre (por ejemplo {@code #request} si el metodo declara
   * {@code void foo(Request request)}).
   *
   * <p><b>Campos sobre el resultado.</b> Una expresion que usa la variable {@code #result}
   * (por ejemplo {@code "#result.estado"}) se resuelve <b>despues</b> de ejecutar el metodo,
   * con el valor de retorno, y aparece solo en {@code observed-process-end} — nunca en start
   * ni en error (no hay resultado). Permite declarar el estado final en la anotacion en vez de
   * emitirlo a mano con {@code addKeyValue} en el cuerpo. Un campo con {@code #result} no
   * puede usar {@code scope = CONTEXT} (el MDC se abre antes de ejecutar).
   */
  String expression();

  /**
   * Cuando {@code true}, el aspecto lanza {@link IllegalStateException} si la expresion no
   * resuelve un valor valido (null, blanco, con CR/LF, o mayor a 256 caracteres). Cuando
   * {@code false}, el campo se omite sin error si no resuelve.
   */
  boolean required() default false;

  /**
   * Destino del campo ademas del log: solo el evento (default), tambien el MDC
   * ({@link ObservedFieldScope#CONTEXT}) o tambien la metrica y el span
   * ({@link ObservedFieldScope#METRIC}).
   *
   * <p>Con {@link ObservedFieldScope#METRIC} el valor se agrega como tag de
   * {@code plataforma.observed.process}: debe ser de baja cardinalidad (un enum, un tipo de proceso),
   * nunca un identificador. Un tag con miles de valores distintos multiplica el costo del
   * backend de metricas.
   */
  ObservedFieldScope scope() default ObservedFieldScope.EVENT;

  /**
   * Cuando {@code true}, el valor resuelto se reemplaza por el string de reemplazo configurado
   * en {@code plataforma.observabilidad.aspecto.mascara.reemplazo} (default {@code *****}) sin
   * evaluar patterns ni bundles. Sirve para marcar como sensible un campo puntual sin depender
   * del guardrail global.
   *
   * <p>Cuando {@code false} (default), el valor se somete al motor de masking: los bundles
   * activos y los {@code patrones-adicionales} lo evaluan. Si ninguno matchea, el valor pasa
   * sin cambios.
   */
  boolean mask() default false;
}
