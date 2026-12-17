package io.github.cpquiroz.observability.aop;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.CompoundExpression;
import org.springframework.expression.spel.ast.PropertyOrFieldReference;
import org.springframework.expression.spel.ast.VariableReference;
import org.springframework.expression.spel.standard.SpelExpression;

/**
 * Detecta si una expresion SpEL {@code #arg.prop.subprop} apunta a una property anotada con
 * {@code @PII} (o cualquier anotacion cuyo {@code getSimpleName()} sea {@code "PII"}, por duck
 * typing).
 *
 * <p>Solo cubre paths simples: variable de arg seguida de encadenamiento de accesos a property
 * o field. Cualquier otro tipo de nodo en el AST (llamadas a metodo, indexers, selecciones,
 * proyecciones) hace que el detector devuelva {@code false} — el consumer usa {@code mask=true}
 * explicito en esos casos.
 *
 * <p>La reflexion se hace lazily por cada resolucion. Un consumer con muchos
 * {@code @ObservedField} y hot paths podria querer una cache, pero SpEL y la reflection modernas
 * son suficientemente rapidas para el volumen tipico de un servicio de integraciones.
 */
final class DetectorPii {

  private static final String NOMBRE_ANOTACION = "PII";

  private DetectorPii() {}

  /**
   * Devuelve {@code true} si la expresion apunta a un target anotado con una anotacion llamada
   * {@code PII}: una variable de parametro directa ({@code #rut} sobre un parametro anotado) o
   * un path simple ({@code #arg.prop.subprop}) cuya property final esta anotada.
   *
   * @param expresion la expresion parseada por {@code SpelExpressionParser}.
   * @param nombresParametros nombres de los parametros del metodo, en orden. Se usan para
   *     resolver el {@code #var} inicial a un parametro del metodo.
   * @param metodo el metodo interceptado; provee tipos y anotaciones de los parametros.
   */
  static boolean marcada(Expression expresion, String[] nombresParametros, Method metodo) {
    if (!(expresion instanceof SpelExpression spel)) {
      return false;
    }
    List<String> ruta = extraerRutaSimple(spel.getAST());
    if (ruta == null || ruta.isEmpty()) {
      return false;
    }
    String nombreVar = ruta.get(0);
    int indiceParametro = indiceDeParametro(nombreVar, nombresParametros);
    if (indiceParametro < 0) {
      return false;
    }
    if (ruta.size() == 1) {
      // Expresion "#param" directa: el target es el parametro mismo — chequear su anotacion.
      return esPii(metodo.getParameters()[indiceParametro]);
    }
    Class<?> tipoActual = metodo.getParameterTypes()[indiceParametro];
    List<AnnotatedElement> anotablesFinales = null;
    for (int i = 1; i < ruta.size(); i++) {
      String propNombre = ruta.get(i);
      PropertyResuelta prop = resolverProperty(tipoActual, propNombre);
      if (prop == null) {
        return false;
      }
      anotablesFinales = prop.anotables();
      tipoActual = prop.tipo();
    }
    if (anotablesFinales == null) {
      return false;
    }
    for (AnnotatedElement elemento : anotablesFinales) {
      if (esPii(elemento)) return true;
    }
    return false;
  }

  /**
   * Recorre el AST y devuelve la ruta como lista de nombres, empezando por la variable de arg
   * ({@code #foo} → {@code "foo"}) seguida de las properties encadenadas. Devuelve {@code null}
   * si el AST contiene algo distinto a variable + PropertyOrFieldReference.
   */
  private static List<String> extraerRutaSimple(SpelNode nodo) {
    if (nodo instanceof VariableReference varRef) {
      List<String> ruta = new ArrayList<>();
      ruta.add(varRef.toStringAST().substring(1)); // "#foo" -> "foo"
      return ruta;
    }
    if (!(nodo instanceof CompoundExpression compound)) {
      return null;
    }
    List<String> ruta = new ArrayList<>();
    for (int i = 0; i < compound.getChildCount(); i++) {
      SpelNode hijo = compound.getChild(i);
      if (i == 0) {
        if (!(hijo instanceof VariableReference varRef)) {
          return null;
        }
        ruta.add(varRef.toStringAST().substring(1));
      } else {
        if (!(hijo instanceof PropertyOrFieldReference propRef)) {
          return null;
        }
        ruta.add(propRef.getName());
      }
    }
    return ruta;
  }

  private static int indiceDeParametro(String nombreVar, String[] nombresParametros) {
    if (nombresParametros == null) {
      return -1;
    }
    for (int i = 0; i < nombresParametros.length; i++) {
      if (nombreVar.equals(nombresParametros[i])) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Busca en {@code tipo} el field, record component o getter con el nombre indicado. Devuelve
   * una {@link PropertyResuelta} con TODOS los elementos anotables asociados a esa property
   * (field + getter + component). El detector luego chequea PII sobre todos.
   */
  private static PropertyResuelta resolverProperty(Class<?> tipo, String nombre) {
    if (tipo == null) return null;
    List<AnnotatedElement> anotables = new ArrayList<>();
    Class<?> tipoRetorno = null;

    if (tipo.isRecord()) {
      for (var component : tipo.getRecordComponents()) {
        if (component.getName().equals(nombre)) {
          anotables.add(component.getAccessor());
          tipoRetorno = component.getType();
          break;
        }
      }
    }

    Field field = campoDeclarado(tipo, nombre);
    if (field != null) {
      anotables.add(field);
      if (tipoRetorno == null) {
        tipoRetorno = field.getType();
      }
    }

    Method getter = getterDeclarado(tipo, nombre);
    if (getter != null) {
      anotables.add(getter);
      if (tipoRetorno == null) {
        tipoRetorno = getter.getReturnType();
      }
    }

    if (anotables.isEmpty() || tipoRetorno == null) {
      return null;
    }
    return new PropertyResuelta(anotables, tipoRetorno);
  }

  private static Field campoDeclarado(Class<?> tipo, String nombre) {
    Class<?> t = tipo;
    while (t != null && t != Object.class) {
      try {
        return t.getDeclaredField(nombre);
      } catch (NoSuchFieldException ignored) {
        t = t.getSuperclass();
      }
    }
    return null;
  }

  private static Method getterDeclarado(Class<?> tipo, String nombre) {
    String pascal = nombre.substring(0, 1).toUpperCase(Locale.ROOT) + nombre.substring(1);
    String[] candidatos = {"get" + pascal, "is" + pascal, nombre};
    for (String candidato : candidatos) {
      try {
        Method m = tipo.getMethod(candidato);
        if (m.getParameterCount() == 0) return m;
      } catch (NoSuchMethodException ignored) {
        // sigue
      }
    }
    return null;
  }

  static boolean esPii(AnnotatedElement elemento) {
    for (Annotation annotation : elemento.getAnnotations()) {
      if (NOMBRE_ANOTACION.equals(annotation.annotationType().getSimpleName())) {
        return true;
      }
    }
    return false;
  }

  private record PropertyResuelta(List<AnnotatedElement> anotables, Class<?> tipo) {}
}
