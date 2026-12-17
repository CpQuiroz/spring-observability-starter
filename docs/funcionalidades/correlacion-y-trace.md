[← Documentación](../README.md)

# Correlación y trace context

Este documento explica la diferencia entre `X-CORRELACION-ID` (correlación de negocio) y `traceId`/`spanId` (OpenTelemetry / W3C Trace Context), cómo cada uno viaja entre servicios y por qué conviven.

## Los dos identificadores

El starter maneja dos identificadores de llamada distribuida que cumplen roles distintos.

| Concepto | Origen | Formato | Público |
|---|---|---|---|
| `X-CORRELACION-ID` | Convención del ecosistema. | `CORR-<UUID v4>`. | Sí. Un usuario final lo puede citar en un ticket. |
| `traceId` | W3C Trace Context. Micrometer Tracing lo popula. | Hex 32 caracteres. | No. Solo se usa en herramientas de observabilidad. |
| `spanId` | W3C Trace Context. Identifica el span activo. | Hex 16 caracteres. | No. |

Los dos viajan juntos en las cabeceras salientes. No hay que elegir.

## `X-CORRELACION-ID` — la correlación de negocio

Cabecera propia del ecosistema. La define el `HeaderCatalog` como cabecera core habilitada por defecto.

Reglas del starter para `X-CORRELACION-ID`:

- Si el request llega con la cabecera y el valor cumple el patrón, el filtro la escribe al MDC tal cual.
- Si no llega o el valor no cumple el patrón, el filtro autogenera `CORR-<UUID v4>`.
- La autogeneración vive exclusivamente en los puntos de entrada: `ObservabilityContextFilter` (HTTP) y `MessagingPropagator` (mensajería). El aspecto `@ObservedProcess` solo lee el MDC: si ningún punto de entrada abrió contexto, el campo no aparece en los logs — una señal visible de que falta abrir el contexto.
- El valor va al MDC bajo la clave `X-CORRELACION-ID`.
- El interceptor Feign la agrega a cada llamada saliente.
- El propagador de mensajería la incluye como atributo del mensaje.
- El customizer de error attributes la agrega al body de errores.

Sirve como identificador de negocio para búsquedas en Grafana, Cloud Logging o el aggregator central. Un cliente que reporta una falla puede pegar el `X-CORRELACION-ID` del response y el equipo encuentra el rastro completo.

## `traceId` y `spanId` — trace context W3C

Estándar de OpenTelemetry / W3C Trace Context. Cualquier herramienta compatible lo entiende (Jaeger, Tempo, Cloud Trace, Datadog).

El starter no genera el `traceId`. Depende de Micrometer Tracing con bridge OpenTelemetry:

1. `spring-boot-starter-actuator`, que llega con el starter, provee el `ObservationRegistry`.
2. El bridge OpenTelemetry crea un span por cada `Observation` que abre el aspecto o el filtro de Spring MVC.
3. Micrometer Tracing agrega automáticamente `traceId` y `spanId` al MDC durante la vida del span.

Un build que excluya `spring-boot-starter-actuator` se queda sin `traceId` ni `spanId` en el MDC, y esos campos salen vacíos en el log.

## Cabeceras W3C

Micrometer Tracing propaga trace context via las cabeceras estándar W3C:

- `traceparent`: `00-<traceId>-<spanId>-01`
- `tracestate`: información de vendor (opcional).

Estas cabeceras se agregan de forma automática a cada llamada saliente cuando Micrometer Tracing está activo. No requieren configuración adicional del consumer.

## Cómo un cliente pasa su propio `X-CORRELACION-ID`

Un cliente que quiere mantener la trazabilidad entre su código y el servicio remoto genera el ID y lo envía:

```bash
curl -X POST https://api.example.com/notificaciones \
  -H "Content-Type: application/json" \
  -H "X-CORRELACION-ID: CORR-550e8400-e29b-41d4-a716-446655440000" \
  -d '{"destinatario":"usr-42"}'
```

El filtro del servicio destino valida el valor contra el patrón (regex UUID v4). Si es válido, lo escribe al MDC y responde con el mismo ID en el header. Si no cumple el patrón, el filtro descarta el valor y autogenera uno nuevo.

**Warning.** El patrón por defecto exige el formato `CORR-<UUID v4>`. Un cliente que envía `12345` recibe un `X-CORRELACION-ID` nuevo generado por el servidor, no un error. El starter sanitiza, jamás rechaza: si el contrato exige el formato exacto, esa validación pertenece al gateway (Apigee) o a la aplicación.

## Propagación entre tres servicios

```mermaid
sequenceDiagram
    participant C as Cliente
    participant A as srv-api
    participant B as srv-notificaciones
    participant D as srv-usuarios

    C->>A: POST /procesos (sin cabeceras)
    Note over A: Filtro genera<br/>X-CORRELACION-ID=CORR-abc<br/>Micrometer Tracing genera<br/>traceId=xyz, spanId=s1
    A->>B: POST /notificar<br/>X-CORRELACION-ID: CORR-abc<br/>traceparent: 00-xyz-s1-01
    Note over B: Filtro lee X-CORRELACION-ID<br/>Tracing crea span s2 hijo de s1<br/>MDC: traceId=xyz, spanId=s2
    B->>D: GET /usuarios/42<br/>X-CORRELACION-ID: CORR-abc<br/>traceparent: 00-xyz-s2-01
    Note over D: MDC hereda misma correlacion<br/>traceId=xyz, spanId=s3 hijo de s2
    D-->>B: 200 OK
    B-->>A: 200 OK
    A-->>C: 201 Created<br/>X-CORRELACION-ID: CORR-abc
```

En Grafana o Tempo el `traceId=xyz` muestra los tres spans con sus duraciones y jerarquía. En Cloud Logging el `X-CORRELACION-ID=CORR-abc` filtra los logs de los tres servicios en la misma línea de tiempo.

## Los cuatro campos en la telemetría

Con Actuator presente, cada log emitido durante una request lleva en el MDC:

- `traceId`: `0af7651916cd43dd8448eb211c80319c`
- `spanId`: `b7ad6b7169203331`
- `X-CORRELACION-ID`: `CORR-550e8400-e29b-41d4-a716-446655440000`
- `X-ID-EVENTO`: `NOTIFICACION_ENVIADA`

El appender OTLP captura todo el MDC (`captureMdcAttributes=*`), así que las cuatro claves — y cualquier cabecera adicional del catálogo — llegan como atributos del `LogRecord` al Collector. En la consola humana, el pattern muestra `X-CORRELACION-ID` en cada línea.

## Cuándo usar cada uno

| Situación | Usar |
|---|---|
| Búsqueda por un ticket de usuario. | `X-CORRELACION-ID`. |
| Análisis de latencia de un caso de uso. | `traceId` (spans en Tempo/Cloud Trace). |
| Correlación entre logs de dos servicios de la plataforma. | Cualquiera. Los dos viajan juntos. |
| Correlación entre logs de un servicio de la plataforma y uno externo. | `traceId` (W3C es estándar). |
| Filtro en Cloud Logging para un problema puntual. | `X-CORRELACION-ID` (formato reconocible por humano). |

## Casos borde

### El `traceId` no aparece en el MDC

`spring-boot-starter-actuator` no está en el classpath — llega con el starter, así que revisar si el build lo excluye. Sin `ObservationRegistry` con handlers de OpenTelemetry, Micrometer Tracing no popula el MDC. El starter loguea WARN al arrancar.

### El `X-CORRELACION-ID` cambia entre request y logs internos

Verificar `spring.task.execution.simple.context-propagation=true`. Sin esa property, el MDC se pierde al saltar de hilo en tareas `@Async`.

### Endpoints asíncronos de Servlet (`DeferredResult`, `Callable`, SSE)

Cubiertos sin configuración: el filtro HTTP se re-aplica en el dispatch ASYNC reusando los atributos resueltos en el primer paso del request. Los logs del procesamiento asíncrono salen con el mismo `X-CORRELACION-ID` que el request original — no se autogeneran valores nuevos en el re-dispatch.

### Un cliente Feign no propaga `X-CORRELACION-ID`

Verificar que `plataforma.observability.propagation.feign-enabled` no esté en `false`. También revisar que la cabecera esté con `propagate: true` en el catálogo.

### Traces distintos entre dos servicios

Verificar que el servicio destino no esté generando su propio `traceparent` en vez de heredar el del request. Micrometer Tracing hereda automático si está activo — el problema suele estar en un middleware que descarta la cabecera.

## Enlaces

- [MDC y correlación](../conceptos/mdc-y-correlacion.md)
- [Micrometer Observation](../conceptos/micrometer-observation.md)
- [Cabeceras HTTP y catálogo](cabeceras-http.md)
- [Propagación de salida](propagacion-salida.md)
