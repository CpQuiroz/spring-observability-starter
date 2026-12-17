package io.github.cpquiroz.observability.mascara;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marca una property de un DTO — o un parametro de metodo — como informacion personal. Cuando
 * un {@code @ObservedField} apunta a una property o parametro anotado con {@code @PII}, el
 * aspecto enmascara el valor resuelto automaticamente, sin necesidad de {@code mask = true} en
 * la anotacion ni de configurar bundles.
 *
 * <p>Ejemplo:
 *
 * <pre>{@code
 * public record ClienteRequest(
 *     String clienteId,
 *     @PII String nombre,
 *     @PII String apellido,
 *     @PII String direccion) {}
 *
 * @ObservedField(name = "nombre", expression = "#request.nombre")   // enmascara auto
 * @ObservedField(name = "clienteId", expression = "#request.id")    // no enmascara
 *
 * // Tambien sobre parametros directos:
 * void consultar(@PII String rut) { ... }
 * @ObservedField(name = "rut", expression = "#rut")                 // enmascara auto
 * }</pre>
 *
 * <p><b>Duck typing.</b> El aspecto no compara contra este tipo especifico. Compara el
 * {@code getSimpleName()} de cada anotacion y matchea si es exactamente {@code PII}. Cualquier
 * anotacion llamada {@code PII} en cualquier package funciona — el consumer puede seguir usando
 * la suya propia, o esta si no tiene.
 *
 * <p><b>Alcance.</b> Aplica cuando la expresion SpEL del {@code @ObservedField} es una variable
 * de parametro ({@code #rut}) o un path simple ({@code #arg.prop}, {@code #arg.subobj.prop}).
 * Para expresiones complejas con seleccion, proyeccion o llamadas a metodo
 * ({@code #items.?[activo].nombre}) el aspecto no puede determinar el target de forma segura y
 * omite el auto-detect. En esos casos, el consumer usa {@code mask = true} explicito.
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface PII {}
