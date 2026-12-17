package io.github.cpquiroz.observability.aop;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;

/**
 * Emite los logs {@code observed-process-start/end/error} para cada
 * {@link ContextoProcesoObservado}. Micrometer dispara el handler en el ciclo de vida de la
 * observation, por lo que el aspecto solo tiene que crear el context y llamar a
 * {@code observation.observe(...)}.
 *
 * <p>Tres decisiones de diseño que vienen de la libreria open source
 * <a href="https://github.com/darkona/logged">logged</a> (creditos en README):
 *
 * <ol>
 *   <li>El logger se obtiene con {@link LoggerFactory#getLogger(Class)} usando la clase
 *       interceptada del context. El log aparece bajo el logger de la clase de negocio, no bajo
 *       el logger del handler.
 *   <li>El origen de la excepcion sale de {@link #primerFrameDeAplicacion(Throwable)}, que
 *       camina el stack y salta prefijos de JDK, Spring, AspectJ y del propio starter. El
 *       primer frame que sobrevive es codigo de aplicacion, incluso despues del re-throw del
 *       aspecto.
 *   <li>Cada fase del handler va dentro de un try/catch defensivo. Un fallo del handler nunca
 *       puede romper el metodo de negocio observado.
 * </ol>
 */
public final class HandlerLogsProcesoObservado
    implements ObservationHandler<ContextoProcesoObservado> {

  static final String NOMBRE_OBSERVATION = "plataforma.observed.process";

  private static final Logger FALLBACK =
      LoggerFactory.getLogger(HandlerLogsProcesoObservado.class);

  private static final String[] PREFIJOS_FRAMEWORK = {
    "java.", "jdk.", "sun.", "org.springframework.", "org.aspectj.",
    "io.github.cpquiroz.observability."
  };

  @Override
  public boolean supportsContext(Observation.Context context) {
    return context instanceof ContextoProcesoObservado
        && NOMBRE_OBSERVATION.equals(context.getName());
  }

  @Override
  public void onStart(ContextoProcesoObservado ctx) {
    if (!ctx.logStart()) {
      return;
    }
    try {
      Logger log = LoggerFactory.getLogger(ctx.claseInterceptada());
      LoggingEventBuilder evento =
          log.atInfo()
              .addKeyValue("operation", ctx.operacion())
              .addKeyValue("method", ctx.metodo());
      agregarAtributosEvento(evento, ctx).log("observed-process-start");
    } catch (Throwable t) {
      FALLBACK.warn("Handler observability fallo emitiendo start: {}", t.toString());
    }
  }

  @Override
  public void onStop(ContextoProcesoObservado ctx) {
    try {
      Logger log = LoggerFactory.getLogger(ctx.claseInterceptada());
      if (ctx.getError() != null) {
        if (ctx.logError()) {
          emitirError(ctx, log);
        }
      } else if (ctx.logEnd()) {
        emitirFin(ctx, log);
      }
    } catch (Throwable t) {
      FALLBACK.warn("Handler observability fallo emitiendo stop: {}", t.toString());
    }
  }

  private static void emitirFin(ContextoProcesoObservado ctx, Logger log) {
    long duracionMs = duracion(ctx);
    boolean lento = ctx.warnSobreMs() >= 0 && duracionMs > ctx.warnSobreMs();
    // warnSobreMs promueve el fin a WARN cuando la operacion supera su umbral declarado:
    // "latencia sospechosa = WARN" sin codigo en el consumer (semantica de logged).
    LoggingEventBuilder evento =
        (lento ? log.atWarn() : log.atInfo())
            .addKeyValue("operation", ctx.operacion())
            .addKeyValue("method", ctx.metodo())
            .addKeyValue("durationMs", duracionMs);
    if (lento) {
      evento = evento.addKeyValue("thresholdMs", ctx.warnSobreMs());
    }
    agregarAtributosEvento(evento, ctx).log("observed-process-end");
  }

  private static void emitirError(ContextoProcesoObservado ctx, Logger log) {
    Throwable error = ctx.getError();
    StackTraceElement origen = primerFrameDeAplicacion(error);
    LoggingEventBuilder evento =
        log.atError()
            .addKeyValue("operation", ctx.operacion())
            .addKeyValue("method", ctx.metodo())
            .addKeyValue("durationMs", duracion(ctx))
            // Nombre segun OTel Semantic Conventions (error.type). Se usa el simple name por
            // cardinalidad; el stack completo viaja igual via setCause.
            .addKeyValue("error.type", error.getClass().getSimpleName())
            .addKeyValue("errorOriginClass", origen.getClassName())
            .addKeyValue("errorOriginMethod", origen.getMethodName())
            .addKeyValue("errorOriginLine", origen.getLineNumber())
            .setCause(error);
    agregarAtributosEvento(evento, ctx).log("observed-process-error");
  }

  /**
   * Camina el stack de la excepcion y salta frames de JDK, Spring, AspectJ y del propio
   * starter. El primer frame que sobrevive es codigo de aplicacion — el origen real del error.
   */
  static StackTraceElement primerFrameDeAplicacion(Throwable e) {
    StackTraceElement[] trace = e == null ? null : e.getStackTrace();
    if (trace == null || trace.length == 0) {
      return new StackTraceElement("desconocido", "desconocido", "desconocido", -1);
    }
    for (StackTraceElement frame : trace) {
      String cn = frame.getClassName();
      boolean esFramework = false;
      for (String prefijo : PREFIJOS_FRAMEWORK) {
        if (cn.startsWith(prefijo)) {
          esFramework = true;
          break;
        }
      }
      if (!esFramework) {
        return frame;
      }
    }
    return trace[0];
  }

  private static long duracion(ContextoProcesoObservado ctx) {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ctx.inicioNanos());
  }

  private static LoggingEventBuilder agregarAtributosEvento(
      LoggingEventBuilder evento, ContextoProcesoObservado ctx) {
    ctx.atributosEvento().forEach(evento::addKeyValue);
    return evento;
  }
}
