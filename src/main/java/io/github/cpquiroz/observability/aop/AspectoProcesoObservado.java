package io.github.cpquiroz.observability.aop;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.contexto.AlcanceObservabilidad;
import io.github.cpquiroz.observability.contexto.ContextoObservabilidad;
import io.github.cpquiroz.observability.mascara.MotorMascara;
import io.micrometer.observation.Observation;
import io.micrometer.observation.Observation.Scope;
import io.micrometer.observation.ObservationRegistry;
import java.lang.reflect.Method;
import java.util.Locale;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.Order;

/**
 * Envuelve cada metodo anotado con {@link ObservedProcess} en una {@link Observation}.
 *
 * <p>El aspecto delega toda la mecanica de logs y de deteccion del origen de excepcion en
 * {@link HandlerLogsProcesoObservado}. Aca solo se resuelven los atributos, se abre el contexto
 * MDC, se crea la observation con {@link ContextoProcesoObservado} y se ejecuta el metodo. La
 * observation dispara los eventos {@code onStart/onStop/onError} en el handler.
 */
@Aspect
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class AspectoProcesoObservado {

  private final ObservationRegistry observationRegistry;
  private final ResolvedorAtributos resolvedor;
  private final boolean logStartHabilitado;

  public AspectoProcesoObservado(
      ObservationRegistry observationRegistry,
      PoliticaCamposObservabilidad politicaCampos,
      CatalogoCabeceras catalogo,
      MotorMascara motorMascara,
      boolean logStartHabilitado) {
    this.observationRegistry = observationRegistry;
    this.resolvedor = new ResolvedorAtributos(politicaCampos, catalogo, motorMascara);
    this.logStartHabilitado = logStartHabilitado;
  }

  @Around("@annotation(io.github.cpquiroz.observability.aop.ObservedProcess)")
  @SuppressWarnings({"try", "PMD.AvoidCatchingGenericException", "PMD.UnusedLocalVariable"})
  public Object observar(ProceedingJoinPoint joinPoint) throws Throwable {
    Method firma = ((MethodSignature) joinPoint.getSignature()).getMethod();
    Method metodo = resolverMetodo(joinPoint, firma);
    ObservedProcess proceso = resolverAnotacion(metodo, firma);
    ResolvedorAtributos.AtributosResueltos atributos =
        resolvedor.resolver(proceso, metodo, joinPoint.getArgs());

    ContextoProcesoObservado ctx =
        new ContextoProcesoObservado(
            metodo.getDeclaringClass(),
            metodo.getName(),
            proceso.operacion(),
            proceso.logStart().resolver(logStartHabilitado),
            proceso.logEnd().resolver(true),
            proceso.logError().resolver(true),
            proceso.warnSobreMs(),
            atributos.evento());

    // Abrimos el MDC ANTES de start() para que el handler vea los atributos de contexto ya
    // aplicados al emitir observed-process-start.
    try (AlcanceObservabilidad alcance = ContextoObservabilidad.abrir(atributos.contexto())) {
      Observation observation =
          Observation.createNotStarted(
                  HandlerLogsProcesoObservado.NOMBRE_OBSERVATION, () -> ctx, observationRegistry)
              // El contextual name es el nombre del span. Micrometer inserta un guion antes de
              // cada mayuscula al derivarlo, asi que una operacion en UPPER_SNAKE_CASE
              // ("REGISTRAR_PROCESO") produciria un nombre ilegible letra por letra
              // ("r-e-g-i-s-t-r-a-r_-p-r-o-c-e-s-o") en Cloud Trace. Se normaliza a
              // minusculas: el tag `operation` conserva el valor original del dominio.
              .contextualName(proceso.operacion().toLowerCase(Locale.ROOT))
              .lowCardinalityKeyValue(ResolvedorAtributos.CAMPO_OPERACION, proceso.operacion());
      // Campos con scope=METRIC: tag de la metrica y atributo del span. Se agregan antes de
      // start() para que esten presentes en toda la vida de la observation.
      atributos.metricas().forEach(observation::lowCardinalityKeyValue);
      observation.start();
      try (Scope scope = observation.openScope()) {
        Object resultado = joinPoint.proceed();
        ResolvedorAtributos.AtributosResultado sobreResultado =
            resolvedor.resolverResultado(atributos.plan(), metodo, joinPoint.getArgs(), resultado);
        ctx.agregarAtributosEvento(sobreResultado.evento());
        sobreResultado.metricas().forEach(observation::lowCardinalityKeyValue);
        observation.lowCardinalityKeyValue("outcome", "SUCCESS");
        return resultado;
      } catch (Throwable error) {
        observation.lowCardinalityKeyValue("outcome", "ERROR");
        observation.lowCardinalityKeyValue("exception.family", error.getClass().getSimpleName());
        observation.error(error);
        throw error;
      } finally {
        observation.stop();
      }
    }
  }

  /**
   * Resuelve el metodo mas especifico del target real. {@code getTarget()} puede ser null en
   * escenarios de proxy exotico: se cae a la firma declarada.
   */
  private static Method resolverMetodo(ProceedingJoinPoint joinPoint, Method firma) {
    Object target = joinPoint.getTarget();
    return target == null ? firma : AopUtils.getMostSpecificMethod(firma, target.getClass());
  }

  /**
   * Busca la anotacion con semantica merged de Spring: cubre el caso de la anotacion declarada
   * en el metodo de la interfaz (donde {@code getAnnotation} sobre el metodo de la clase
   * devolveria null) y de meta-anotaciones futuras.
   */
  private static ObservedProcess resolverAnotacion(Method metodo, Method firma) {
    ObservedProcess proceso = AnnotatedElementUtils.findMergedAnnotation(metodo, ObservedProcess.class);
    if (proceso == null) {
      proceso = AnnotatedElementUtils.findMergedAnnotation(firma, ObservedProcess.class);
    }
    if (proceso == null) {
      throw new IllegalStateException(
          "No se encontro @ObservedProcess en " + metodo + " ni en su firma declarada");
    }
    return proceso;
  }
}
