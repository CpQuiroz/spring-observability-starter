package io.github.cpquiroz.observability.aop;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

/**
 * Detecta en el arranque anotaciones {@link ObservedProcess} que Spring AOP no puede
 * interceptar: metodos privados, {@code static} o {@code final}. El peligro real de la
 * limitacion de Spring AOP no es la falta de soporte, sino el <b>no-op silencioso</b>: el dev
 * anota un metodo privado, cree que esta observado, y nadie se entera hasta el incidente.
 *
 * <p>La self-invocation ({@code this.metodo()}) no es detectable estaticamente — es una
 * propiedad del call-site — y queda cubierta por documentacion y por la regla ArchUnit
 * complementaria de una libreria de reglas de arquitectura.
 *
 * <p>Modo configurable con {@code plataforma.observabilidad.aspecto.validar-interceptables}:
 * {@code warn} (default), {@code fail} (aborta el arranque) u {@code off}.
 */
public final class ValidadorProcesosObservados implements BeanPostProcessor {

  /** Modo de reaccion ante una anotacion no interceptable. */
  public enum Modo {
    OFF,
    WARN,
    FAIL;

    public static Modo desde(String valor) {
      if (valor == null || valor.isBlank()) {
        return WARN;
      }
      try {
        return Modo.valueOf(valor.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException invalido) {
        return WARN;
      }
    }
  }

  private static final Logger LOG = LoggerFactory.getLogger(ValidadorProcesosObservados.class);

  private final Modo modo;
  private final Set<Class<?>> clasesRevisadas = ConcurrentHashMap.newKeySet();

  public ValidadorProcesosObservados(Modo modo) {
    this.modo = modo;
  }

  @Override
  public Object postProcessAfterInitialization(Object bean, String beanName) {
    if (modo == Modo.OFF) {
      return bean;
    }
    Class<?> clase = ClassUtils.getUserClass(bean);
    if (!clasesRevisadas.add(clase)) {
      return bean;
    }
    for (Method metodo : clase.getDeclaredMethods()) {
      if (!AnnotatedElementUtils.hasAnnotation(metodo, ObservedProcess.class)) {
        continue;
      }
      String problema = problemaDeInterceptacion(metodo);
      if (problema == null) {
        continue;
      }
      String mensaje =
          "@ObservedProcess en "
              + clase.getName()
              + "#"
              + metodo.getName()
              + " no sera interceptado por Spring AOP: el metodo "
              + problema
              + ". La anotacion es un no-op silencioso — extrae el metodo a un colaborador"
              + " publico o elimina la anotacion. (Control:"
              + " plataforma.observabilidad.aspecto.validar-interceptables)";
      if (modo == Modo.FAIL) {
        throw new BeanCreationException(beanName, mensaje);
      }
      LOG.warn(mensaje);
    }
    return bean;
  }

  private static String problemaDeInterceptacion(Method metodo) {
    int mods = metodo.getModifiers();
    if (Modifier.isStatic(mods)) {
      return "es static";
    }
    if (Modifier.isPrivate(mods)) {
      return "es private";
    }
    if (!Modifier.isPublic(mods)) {
      return "no es public (Spring AOP solo intercepta metodos publicos)";
    }
    if (Modifier.isFinal(mods)) {
      return "es final (CGLIB no puede sobreescribirlo)";
    }
    return null;
  }
}
