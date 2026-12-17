[← Documentación](../README.md)

# MDC y correlación

Este documento explica qué es el MDC de SLF4J, cómo el starter `platform-observability-starter` lo alimenta, qué claves aparecen en cada log y cómo la correlación viaja entre servicios.

## Qué es el MDC

El MDC (Mapped Diagnostic Context) es un mapa `String -> String` asociado al hilo actual. SLF4J lo expone via `org.slf4j.MDC`. Cualquier log emitido durante la vida del hilo incluye las entradas del MDC como parte del evento.

Los consumidores del MDC lo insertan en el evento serializado: el `OpenTelemetryAppender` del starter lo captura como atributos del `LogRecord` OTLP (`captureMdcAttributes=*`), la consola humana lo muestra en el pattern, y el structured logging nativo de Boot (`logging.structured.format.console=ecs`) lo incluye en el JSON. Un log estructurado incluye entonces las claves sin que el código de negocio las mencione.

## Claves estándar que emite el starter

Cuatro claves aparecen en el MDC de una request típica:

| Clave | Origen | Formato típico |
|---|---|---|
| `X-CORRELACION-ID` | Cabecera HTTP o autogenerada por el filtro. | `CORR-<UUID v4>` |
| `X-ID-EVENTO` | Cabecera HTTP o resuelto por `@ObservedProcess.idEvento`. | `UPPER_SNAKE_CASE` |
| `traceId` | Micrometer Tracing lo escribe automático cuando hay `ObservationRegistry` con handlers OpenTelemetry. | Hex 32 chars. |
| `spanId` | Igual que `traceId`, corresponde al span activo. | Hex 16 chars. |

Las cabeceras adicionales del catálogo también van al MDC y viajan por OTLP sin configuración extra: el appender captura todo el MDC.

## Cómo el starter alimenta el MDC

El starter tiene tres puertas de entrada al MDC. Cada una abre un alcance con `try-with-resources` y lo cierra al terminar.

1. **`FiltroContextoObservabilidadHttp`** — filtro servlet que lee las cabeceras del catálogo desde el request. Sanitiza cada valor contra su patrón regex (un valor inválido se descarta, jamás se rechaza el request). Autogenera cuando corresponde. Escribe todo al MDC. Al terminar la cadena de filtros restaura el estado previo. El filtro además se re-aplica en el dispatch ASYNC de Servlet (`DeferredResult`, `Callable`, SSE): el hilo del dispatch es distinto al del request original y su MDC arranca vacío; el re-dispatch reusa los atributos resueltos en el primer paso, así que los logs del procesamiento asíncrono salen con la misma correlación, sin acuñar valores nuevos.
2. **`AspectoProcesoObservado`** — abre el MDC con los `@ObservedField` de `scope = CONTEXT` antes de crear la `Observation`. El aspecto también propaga la operación y el evento.
3. **`PropagadorMensajeriaObservabilidad.abrirContexto(...)`** — puerta para consumidores de mensajes. Sanitiza las cabeceras del catálogo, autogenera las que corresponden, extrae trace context W3C, escribe el MDC.

Todas las puertas devuelven un `AlcanceObservabilidad` (`AutoCloseable`) que al cierre restaura **solo las claves que ese alcance escribió**: recupera el valor previo si existía o las remueve si no. Las claves que otros componentes agreguen durante el alcance — `traceId`/`spanId` de Micrometer, claves propias del consumer — no se tocan. Esto garantiza que un hilo reciclado nunca hereda entradas de una ejecución anterior, sin arrasar contexto ajeno.

**Solo los puntos de entrada autogeneran.** La autogeneración de `X-CORRELACION-ID` (y de cualquier cabecera con `autogenerar-prefijo`) vive exclusivamente en los tres adaptadores de entrada del starter: el filtro HTTP, el propagador de mensajería y el `IniciadorContextoObservabilidad` (procesos sin HTTP ni mensajería). El aspecto `@ObservedProcess` solo lee el MDC: si ningún punto de entrada abrió contexto, la correlación simplemente no aparece en los logs, y esa ausencia es la señal visible de que falta abrirlo.

Que el aspecto no acuñe es deliberado: puede envolver métodos a cualquier profundidad del stack, así que si generara una correlación al no encontrarla, un método interno invocado sin contexto partiría la transacción en dos identificadores distintos, en silencio. El borde sabe que es borde; el aspecto no.

## Procesos sin HTTP ni mensajería

Un job de Cloud Scheduler, un método `@Scheduled`, un Cloud Run gatillado por Eventarc o un `CommandLineRunner` no pasan por el filtro ni por el propagador. Para esos casos el starter publica `IniciadorContextoObservabilidad` como bean:

```java
@Component
public class CargaDiariaArchivos {

    private final IniciadorContextoObservabilidad iniciador;

    @Scheduled(cron = "0 0 6 * * *")
    public void ejecutar() {
        // El proceso nace aquí: se acuña una correlación nueva.
        try (var alcance = iniciador.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
            proceso.ejecutar();
        }
    }

    public void procesarArchivoRecibido(EventoGcs evento) {
        // El proceso continúa una transacción que empezó en otro sistema.
        try (var alcance =
                iniciador.continuar(evento.correlacionOrigen(), "PROCESO_ARCHIVO_GCS")) {
            proceso.ejecutar(evento.archivo());
        }
    }
}
```

`continuar(...)` es el que más importa cuando el disparador trae correlación (el `dag_run.conf` de Composer, la metadata del objeto GCS, un atributo del evento): heredarla mantiene viva la traza end-to-end, mientras que acuñar una nueva corta el rastro justo en el salto entre sistemas. Si el valor recibido no cumple el patrón del catálogo se descarta y se autogenera — la misma política de sanitización que aplican los otros dos bordes.

El iniciador lee el nombre y el prefijo del catálogo, así que un consumer que renombró la cabecera no necesita cambiar código. El `idEvento`, en cambio, es una constante del código: un valor que no cumple el patrón lanza `IllegalArgumentException` en vez de sanitizarse en silencio.

## Propagación entre servicios

Un servicio que recibe una request propaga la correlación a las llamadas salientes. El interceptor OpenFeign lee el MDC actual y agrega las cabeceras `propagar=true` del catálogo. Para mensajería, `PropagadorMensajeriaObservabilidad.atributosSalida()` devuelve el mapa listo para adjuntar como atributos del mensaje.

Cadena típica de una request que atraviesa tres servicios:

```mermaid
sequenceDiagram
    participant C as Cliente
    participant A as srv-api
    participant B as srv-notificaciones
    participant D as srv-usuarios

    C->>A: POST /procesos (sin X-CORRELACION-ID)
    Note over A: Filtro autogenera<br/>X-CORRELACION-ID = CORR-abc
    A->>B: POST /notificar<br/>X-CORRELACION-ID: CORR-abc<br/>traceparent: 00-...
    Note over B: Filtro lee cabeceras<br/>y escribe MDC
    B->>D: GET /usuarios/42<br/>X-CORRELACION-ID: CORR-abc<br/>traceparent: 00-...
    Note over D: MDC hereda misma<br/>correlación
    D-->>B: 200 OK
    B-->>A: 200 OK
    A-->>C: 201 Created<br/>X-CORRELACION-ID: CORR-abc
```

Cualquier log de los tres servicios lleva `X-CORRELACION-ID=CORR-abc` en el MDC. Al buscar por esa clave en el log aggregator central aparece la traza completa de la operación.

## Diferencia entre correlación y trace context

Ambos identifican una llamada distribuida. Cumplen roles distintos y conviven en el mismo log:

- **`X-CORRELACION-ID`** — convención del ecosistema. El starter la maneja como cabecera propia. Sirve para búsquedas en Grafana o Cloud Logging por un identificador que el usuario final puede citar en un ticket.
- **`traceparent` / `tracestate`** — estándar W3C Trace Context. Cualquier herramienta compatible con OpenTelemetry lo entiende. El `traceId` y `spanId` derivan de aquí y llegan al MDC via Micrometer Tracing.

Los dos viajan juntos en las cabeceras salientes. No hay que elegir.

## Casos borde con hilos manuales y executors

El MDC es `ThreadLocal`. Un hilo nuevo no hereda el MDC del hilo padre salvo que el runtime lo propague. Situaciones a tener en cuenta:

- **`CompletableFuture.supplyAsync(...)` con executor default** — el `ForkJoinPool.commonPool()` no propaga MDC. El log dentro del `supplyAsync` sale sin correlación.
- **`ExecutorService` propio** — un `ThreadPoolTaskExecutor` no propaga MDC salvo que se configure.
- **`@Async`** — el executor default de Spring no propaga MDC salvo que se active la property.

Cómo resolver:

```yaml
spring:
  task.execution.simple.context-propagation: true # @Async default
```

Para un `ThreadPoolTaskExecutor` custom:

```java
@Bean
public ThreadPoolTaskExecutor miExecutor() {
    var executor = new ThreadPoolTaskExecutor();
    executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
    return executor;
}
```

Para código que crea hilos a mano o usa un executor sin decorator, abre el contexto de forma explícita antes de la llamada:

```java
Map<String, String> mdcSnapshot = ContextoObservabilidad.actual();
executor.submit(() -> {
    try (var alcance = ContextoObservabilidad.abrir(mdcSnapshot)) {
        casoDeUso.ejecutar();
    }
});
```

Para el detalle de virtual threads (Java 21) y el patrón de cierre correcto, ver [virtual-threads.md](virtual-threads.md).

## Regla dura: no escribir manualmente al MDC en código de negocio

El código de negocio no debe llamar a `MDC.put(...)` ni `MDC.remove(...)`. Toda escritura al MDC pasa por el starter:

- Una request HTTP entra via `FiltroContextoObservabilidadHttp`.
- Un método instrumentado usa `@ObservedProcess` con `@ObservedField(scope = CONTEXT)` para agregar claves al MDC.
- Un job batch, un `@Scheduled` o un trigger usa `IniciadorContextoObservabilidad.abrirNuevo(...)` o `continuar(...)`. `ContextoObservabilidad.abrir(...)` directo queda para agregar atributos propios a un contexto ya abierto, o para restaurar un snapshot al saltar de hilo.
- Un consumidor de mensajes usa `PropagadorMensajeriaObservabilidad.abrirContexto(...)`.

Escribir al MDC sin cerrar el alcance ensucia el hilo. En pools de hilos (Tomcat, virtual threads, executors) el hilo se recicla y la próxima ejecución hereda las claves colgadas. El resultado son logs de una request atribuidos a otra.

## Regla dura: los logs internos no repiten el contexto

La contracara de la regla anterior: el código de negocio tampoco debe **re-adjuntar** el contexto que el MDC ya lleva. Un `log.info("Notificación {} guardada", id)` común ya sale con `X-CORRELACION-ID`, `X-ID-EVENTO`, `traceId` y `spanId` — en la consola por el pattern, y en OTLP porque el appender captura el MDC completo.

Anti-patrón (cinco líneas para un log, y duplica lo que el starter ya hace):

```java
log.atInfo()
    .addKeyValue("X-CORRELACION-ID", MDC.get("X-CORRELACION-ID"))
    .addKeyValue("X-ID-EVENTO", "NOTIFICACION_ENVIADA")
    .addKeyValue("id", guardada.id())
    .log("Notificación guardada");
```

Forma correcta (una línea, mismo resultado consultable):

```java
log.info("Notificación {} guardada", guardada.id());
```

La API fluida con `addKeyValue` queda reservada para un caso excepcional: un evento puntual con un campo que necesita ser consultable por sí mismo en Cloud Logging y que no puede declararse como `@ObservedField`. El caso que parecería requerirlo —un dato que solo se conoce al terminar el método, como el estado final— se cubre con un `@ObservedField` de expresión `#result` (por ejemplo `"#result.estado"`), que se resuelve después de ejecutar y aparece en `observed-process-end` sin código en el cuerpo. La excepción legítima que queda es el valor intermedio, el que no está ni en los argumentos ni en el resultado. Si un método acumula varios `addKeyValue`, la señal es que falta un `@ObservedProcess` con sus `fields` — el contexto pertenece a la anotación, no al cuerpo.

## Enlaces

- [`@ObservedProcess` y `@ObservedField`](../funcionalidades/observed-process.md)
- [Cabeceras HTTP y catálogo](../funcionalidades/cabeceras-http.md)
- [Virtual threads](virtual-threads.md)
- [Micrometer Observation](micrometer-observation.md)
