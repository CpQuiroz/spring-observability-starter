[← Documentación](../README.md)

# Micrometer Observation

Este documento explica qué es la Micrometer Observation API, por qué es el motor del aspecto `@ObservedProcess` y cómo integrar handlers propios sin tocar código del starter.

## Qué es Micrometer Observation

Micrometer Observation es una API unificada para instrumentar una operación de negocio y producir, en un solo paso, tres artefactos de telemetría:

- Una **métrica** (`Timer`, `Counter`) que registra duración y frecuencia.
- Una **traza** (`Span`) que se propaga entre servicios como parte del contexto W3C.
- Un **log** estructurado emitido por un handler suscrito al ciclo de vida.

El código de aplicación abre una `Observation`, ejecuta el trabajo y la cierra. Los handlers registrados en el `ObservationRegistry` reciben los eventos y producen los artefactos. El código de negocio no menciona `Timer`, `Span` ni `Logger`.

Sin la Observation API, cada método tendría que instrumentarse tres veces —una por Micrometer, una por OpenTelemetry, una por el logger. Con la API, la instrumentación es única.

## Relación con Span y Timer

Una `Observation` es un envoltorio que orquesta el ciclo de vida de otros artefactos. Cuando el `ObservationRegistry` tiene handlers registrados, cada evento del ciclo se traduce a los artefactos correspondientes.

| Handler registrado | Artefacto producido |
|---|---|
| `DefaultMeterObservationHandler` | `Timer` en el `MeterRegistry` — duración total y contadores por outcome. |
| `TracingObservationHandler` (Micrometer Tracing) | `Span` en el tracer activo — se exporta por OTLP. |
| `HandlerLogsProcesoObservado` (este starter) | Logs `observed-process-start/end/error` con la firma del método y los `@ObservedField`. |

Con `spring-boot-starter-actuator` y `micrometer-tracing-bridge-otel` en el classpath, Spring Boot registra los primeros dos automáticamente. El tercero lo aporta este starter via autoconfig.

## El patrón del starter

El aspecto `AspectoProcesoObservado` intercepta cada método anotado con `@ObservedProcess`. Su responsabilidad es crear el `Observation.Context` correcto y delegar el ciclo de vida al `ObservationRegistry`. No conoce loggers, timers ni spans.

Pasos del aspecto en una invocación:

1. Obtiene el plan del método desde la cache de `ResolvedorAtributos`. Todo lo derivable de `(Method, anotación)` — parseo SpEL, validación de nombres, choque con el catálogo, detección de `@PII` y de `#result` — se calcula una sola vez, en la primera invocación, y se reutiliza en las siguientes.
2. Evalúa las expresiones de los `@ObservedField` sobre los argumentos (los campos con `#result` se evalúan después de ejecutar el método).
3. Abre el MDC con los atributos de `scope = CONTEXT`.
4. Construye un `ContextoProcesoObservado` con la clase interceptada, el método, la operación y los atributos de evento.
5. Crea la `Observation` con nombre `plataforma.observed.process` y ese context como supplier.
6. Ejecuta `observation.start()`, `joinPoint.proceed()`, `observation.stop()`.

El costo por invocación se reduce a evaluar expresiones ya parseadas y validar valores — la reflexión y el parseo SpEL no se repiten por llamada.

`HandlerLogsProcesoObservado` es un `ObservationHandler<ContextoProcesoObservado>` que Spring Boot registra en el `ObservationRegistry`. Escucha el ciclo de vida y emite un log por evento con el logger de la clase de negocio.

El `ObservationRegistry` es el punto de unión. Cualquier handler adicional que el consumer registre como bean recibe los mismos eventos sin cambios al aspecto.

## Ciclo de vida

Cada `Observation` recorre cuatro fases. El handler recibe una llamada por cada una.

```mermaid
sequenceDiagram
    participant App as Metodo @ObservedProcess
    participant Aspect as AspectoProcesoObservado
    participant Reg as ObservationRegistry
    participant Hnd as HandlerLogsProcesoObservado

    App->>Aspect: invocacion
    Aspect->>Reg: Observation.createNotStarted(plataforma.observed.process, ctx)
    Aspect->>Reg: observation.start()
    Reg->>Hnd: onStart(ctx)
    Hnd-->>App: log observed-process-start

    alt exito
        Aspect->>App: joinPoint.proceed()
        App-->>Aspect: resultado
        Aspect->>Reg: observation.stop()
        Reg->>Hnd: onStop(ctx)
        Hnd-->>App: log observed-process-end
    else error
        Aspect->>App: joinPoint.proceed()
        App-->>Aspect: excepcion
        Aspect->>Reg: observation.error(t)
        Reg->>Hnd: onError(ctx)
        Aspect->>Reg: observation.stop()
        Reg->>Hnd: onStop(ctx)
        Hnd-->>App: log observed-process-error
    end
```

`onEvent` existe para señales intermedias (marcadores dentro del método). El starter no lo usa. Un handler propio puede reaccionar a `onEvent` sin cambios al aspecto.

`onError` se dispara antes de `onStop`. Micrometer garantiza que `onStop` siempre se ejecuta, incluso con excepción. Por eso `HandlerLogsProcesoObservado` emite `observed-process-error` desde `onStop` (leyendo `ctx.getError()`) en vez de desde `onError` — evita duplicación de logs si otro handler falla en `onError`.

## Agregar un handler propio

El consumer puede registrar un `ObservationHandler<ContextoProcesoObservado>` como bean. Spring Boot lo agrega al `ObservationRegistry` automáticamente via `ObservationRegistryPostProcessor`. El handler recibe los mismos eventos que el default sin reemplazarlo.

Ejemplo — un handler que agrega atributos custom al `Span` OpenTelemetry activo:

```java
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.opentelemetry.api.trace.Span;
import org.springframework.stereotype.Component;
import io.github.cpquiroz.observability.aop.ContextoProcesoObservado;
import io.github.cpquiroz.observability.aop.HandlerLogsProcesoObservado;

@Component
public class HandlerAtributosSpan implements ObservationHandler<ContextoProcesoObservado> {

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof ContextoProcesoObservado
            && HandlerLogsProcesoObservado.NOMBRE_OBSERVATION.equals(context.getName());
    }

    @Override
    public void onStart(ContextoProcesoObservado ctx) {
        Span span = Span.current();
        span.setAttribute("plataforma.metodo", ctx.metodo());
        span.setAttribute("plataforma.operacion", ctx.operacion());
    }
}
```

Reglas para no romper el aspecto:

- El `supportsContext` debe filtrar por `instanceof ContextoProcesoObservado` **y** por el nombre `plataforma.observed.process`. Sin el filtro por nombre, el handler recibe observations de otras librerías que también usen `Observation.Context` genérico.
- Encerrar cada fase en `try/catch`. Un handler que lanza excepción interrumpe la cadena de handlers y ensucia el resultado del método observado. `HandlerLogsProcesoObservado` sigue esta regla como referencia.
- No mutar el `ContextoProcesoObservado`. Es un carrier de solo lectura para el handler.

Para observar todas las observations del sistema, no solo las del aspecto, implementar `ObservationHandler<Observation.Context>` sin filtro por nombre. Útil para métricas transversales.

## Sin `ObservationRegistry` en el classpath

El aspecto está autoconfigurado con el `ObservationRegistry` del contexto Spring. Cuando el consumer no incluye `spring-boot-starter-actuator` y no expone su propio `ObservationRegistry` bean, el autoconfig resuelve el registry `ObservationRegistry.NOOP`.

Con `NOOP`:

- El aspecto sigue creando y cerrando la `Observation`.
- Los handlers **no** se registran (no hay registry real donde ponerlos).
- El log `observed-process-*` **no** se emite (`HandlerLogsProcesoObservado` no recibe eventos).
- No se produce `Timer`, `Span` ni exportación OTLP.

El starter detecta esta situación al arrancar y emite un WARN naranja bold en la consola:

```
[plataforma-observability] No hay ObservationRegistry en el contexto. El aspecto
@ObservedProcess emite logs pero NO produce metricas ni spans OpenTelemetry.
Agrega spring-boot-starter-actuator (o expone un ObservationRegistry propio)
para habilitar la instrumentacion completa.
```

El WARN respeta `spring.output.ansi.enabled`. En una consola sin soporte ANSI aparece como texto plano.

Para habilitar la instrumentación completa basta con agregar Actuator al `build.gradle`:

```groovy
dependencies {
    implementation 'org.springframework.boot:spring-boot-starter-actuator'
}
```

Con Actuator presente, `ObservationAutoConfiguration` construye el registry real, `ObservationRegistryPostProcessor` registra los handlers beans (incluido `HandlerLogsProcesoObservado`) y los logs vuelven a emitirse.

## Enlaces

- [`@ObservedProcess` y `@ObservedField`](../funcionalidades/observed-process.md)
- [MDC y correlación](mdc-y-correlacion.md)
- [Virtual threads](virtual-threads.md)
