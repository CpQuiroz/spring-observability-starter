[← Documentación](../README.md)

# Properties del starter

Referencia exhaustiva del namespace `plataforma.observability.*`. Cada tabla lista la property, su default y el efecto de cambiar el valor. Los defaults salen de las clases `@ConfigurationProperties` del starter y del metadata JSON. No se documenta ninguna property inventada.

Para el detalle de perfiles de Logback (que también seleccionan qué appenders quedan en el root), ver [Perfiles de Logback](perfiles-logback.md).

## `plataforma.observability.http.*`

Filtro HTTP de contexto y `ErrorAttributes` enriquecido.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.http.context-enabled` | `true` | Registra `ObservabilityContextFilter` que traslada las cabeceras del catálogo al MDC. Desactivar en servicios batch sin capa HTTP. |
| `plataforma.observability.http.error-attributes-enabled` | `true` | Registra un `ErrorAttributes` que agrega `traceId`, `spanId` y las cabeceras propagables al JSON de respuestas de error de Spring Boot. Un consumer que declara su propio bean `ErrorAttributes` gana sin conflicto (`@ConditionalOnMissingBean`). |
| `plataforma.observability.http.excluded-paths` | `/actuator/**`, `/swagger-ui/**`, `/v3/api-docs/**` | Rutas donde el filtro HTTP del starter no actúa: probes y management de Actuator y documentación de API. Un valor propio reemplaza la lista completa; incluir estas rutas explícitamente si quieres conservar el comportamiento. |

**Aviso.** El starter no valida contratos HTTP ni responde 400 por cabeceras faltantes o inválidas. Un valor que no cumple el patrón de su cabecera simplemente se descarta (sanitización). La validación de contrato pertenece al gateway (Apigee) o a la aplicación.

## `plataforma.observability.headers.*`

Catálogo de cabeceras. Dos core (`correlation`, `event`) más una lista abierta de cabeceras extra.

### `plataforma.observability.headers.correlation.*`

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.headers.correlation.enabled` | `true` | Con `false`, la cabecera sale del catálogo por completo. Ningún componente la lee, propaga ni autogenera. |
| `plataforma.observability.headers.correlation.name` | `X-CORRELACION-ID` | Nombre del header HTTP y clave del MDC. Las búsquedas del catálogo son case-insensitive (RFC 9110); la propagación usa este nombre canónico. |
| `plataforma.observability.headers.correlation.propagate` | `true` | El interceptor Feign y los propagadores de mensajería incluyen la cabecera en llamadas salientes. Incompatible con `mask.active=true`. |
| `plataforma.observability.headers.correlation.autogenerate` | `true` | Con `false`, no autogenera aunque haya `autogenerate-prefix` configurado. |
| `plataforma.observability.headers.correlation.autogenerate-prefix` | `CORR-` | Prefijo del valor autogenerado. El resultado es `prefijo + UUID v4`. |
| `plataforma.observability.headers.correlation.required` | `false` | Con `true`, si la cabecera no llega y no se autogenera, se emite un WARN una vez por proceso y el contexto continúa sin esa clave. Nunca rechaza el request: la capa de observabilidad observa. |
| `plataforma.observability.headers.correlation.generator` | (sin default) | Nombre del bean `HeaderValueGenerator` que produce el valor autogenerado. Sin declarar, el default es prefijo más UUID v4. Un nombre que no corresponde a ningún bean aborta el arranque. |
| `plataforma.observability.headers.correlation.pattern` | `(?i)^CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$` | Regex que sanitiza el valor recibido. Un valor que no cumple el patrón se descarta — el request jamás se rechaza. Si `autogenerate=true`, se reemplaza por uno nuevo. |

Bloque `plataforma.observability.headers.correlation.mask.*` disponible con los mismos fields que la sección de máscaras (ver más abajo).

### `plataforma.observability.headers.event.*`

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.headers.event.enabled` | `true` | Con `false`, la cabecera sale del catálogo. |
| `plataforma.observability.headers.event.name` | `X-ID-EVENTO` | Nombre del header HTTP y clave del MDC. |
| `plataforma.observability.headers.event.propagate` | `true` | Se incluye en llamadas Feign y mensajes salientes. Incompatible con `mask.active=true`. |
| `plataforma.observability.headers.event.autogenerate` | `false` | Con `true`, se rellena cuando no llega. Apagado por default: el evento de negocio lo declara quien conoce el negocio, normalmente con `@ObservedProcess.eventId`. |
| `plataforma.observability.headers.event.autogenerate-prefix` | (sin default) | Prefijo del valor autogenerado por defecto. |
| `plataforma.observability.headers.event.required` | `false` | WARN una vez cuando no llega y no se autogenera. |
| `plataforma.observability.headers.event.generator` | (sin default) | Nombre del bean `HeaderValueGenerator` propio. |
| `plataforma.observability.headers.event.pattern` | `^[A-Z][A-Z0-9_]{0,127}$` | Regex que sanitiza el valor. Descarta cualquier valor que no sea `UPPER_SNAKE_CASE`. |

Un valor autogenerado tiene que cumplir el patrón de su propia cabecera. Con el patrón por defecto de `X-ID-EVENTO`, un UUID no lo cumple: activar `autogenerate` aquí casi siempre implica declarar también un `generator` que produzca `UPPER_SNAKE_CASE`, o relajar el patrón. Lo habitual es dejarlo apagado y declarar el evento con `@ObservedProcess.eventId`.

### `plataforma.observability.headers.extra[]`

Lista abierta de cabeceras que declara el consumer. Cada elemento acepta:

| Property | Default | Efecto |
|---|---|---|
| `name` | (sin default) | Obligatorio. Nombre del header HTTP y clave del MDC. No puede repetir (case-insensitive) el nombre de una core ni de otra extra. |
| `propagate` | `true` | Se incluye en llamadas Feign y mensajes salientes. Incompatible con `mask.active=true`. |
| `pattern` | (sin default) | Regex opcional que sanitiza el valor recibido. Un valor que no cumple se descarta. |
| `autogenerate` | `false` | Con `true`, los puntos de entrada (filtro HTTP y propagador de mensajería) rellenan la cabecera cuando falta o no cumple el patrón. Declarar `autogenerate-prefix` también la activa, de modo que una cabecera que solo quiere un UUID con prefijo se configura con una sola clave. |
| `autogenerate-prefix` | (sin default) | Prefijo del valor que produce el generador por defecto. El resultado es prefijo más UUID. |
| `required` | `false` | Con `true`, si no llega y no se autogenera, se emite un WARN una vez por proceso y el contexto continúa sin esa clave. Nunca rechaza el request. |
| `generator` | (sin default) | Nombre del bean `HeaderValueGenerator` que produce el valor. Sin declarar, el default es prefijo más UUID. |
| `mask.*` | Ver abajo | Política de masking del valor al escribirlo al MDC. |

Ejemplo:

```yaml
plataforma:
  observability:
    headers:
      extra:
        - name: X-TENANT-ID
          propagate: true
          pattern: "^[a-z]{2,8}$"
        - name: X-CANAL
          propagate: true
          autogenerate-prefix: CANAL-
        - name: X-ID-TRANSACCION
          propagate: true
          required: true
          autogenerate: true
          generator: generadorFolio
```

### Generadores propios

El valor autogenerado por defecto es prefijo más UUID v4, que sirve para un identificador opaco. Cuando la regla del negocio es otra — un correlativo con el código de la institución, un folio que sale de un secuenciador, un identificador que debe cumplir el formato de un tercero — el consumer expone un bean y lo referencia por nombre desde esa cabecera:

```java
@Bean
HeaderValueGenerator generadorFolio(SecuenciadorFolios secuenciador) {
  return definition -> "FOL-" + secuenciador.siguiente();
}
```

El bean atiende todos los requests, así que tiene que ser seguro para uso concurrente. El valor que devuelve pasa por las mismas reglas que uno recibido: se descarta si está en blanco, si supera 256 caracteres, si trae CR o LF, o si no cumple el `pattern` declarado para esa cabecera — un generador no puede saltarse el contrato de su propia cabecera. Devolver `null` es válido y deja la cabecera ausente. Detalle en [Cabeceras HTTP](../funcionalidades/cabeceras-http.md#generadores-propios).

**Aviso.** La lista `extra` se puede refrescar en runtime desde un config server. El catálogo se reconstruye en el siguiente refresh de propiedades. Un cambio en las core requiere reinicio.

### `plataforma.observability.headers.<cabecera>.mask.*`

Masking configurable sobre el valor de una cabecera. Aplica a las core y a cada elemento de `extra`. El valor enmascarado existe solo en el MDC y los logs locales — jamás viaja.

| Property | Default | Efecto |
|---|---|---|
| `mask.active` | `false` | Con `true`, aplica la máscara antes de escribir el valor al MDC. Incompatible con `propagate=true`. |
| `mask.pattern` | (sin default) | Regex que identifica la porción del valor a enmascarar. Sin patrón, el valor completo se reemplaza. |
| `mask.replacement` | (sin default; `*****` efectivo) | String que sustituye la porción capturada. Soporta backreferences (`$1`, `${nombre}`). |

**Invariantes fail-fast.** El catálogo valida al arrancar y lanza `IllegalArgumentException` si:

- Hay nombres duplicados en el catálogo (comparación case-insensitive, RFC 9110): una extra no puede pisar una core ni a otra extra.
- Una cabecera tiene `mask.active=true` y `propagate=true` a la vez: una cabecera enmascarada no debe viajar a otros servicios.
- El `pattern` o el `mask.pattern` no compilan como regex, o el `mask.replacement` usa backreferences que el patrón no define (`$3` con dos grupos, `${grupo}` inexistente, `$` o `\` colgantes).

## `plataforma.observability.aspect.*`

Aspecto de procesos observados.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.aspect.enabled` | `true` | Activa el aspecto `@ObservedProcess` y el motor de máscara. Con `false`, toda la instrumentación AOP del starter se apaga. |
| `plataforma.observability.aspect.log-start-enabled` | `true` | Comportamiento global de `observed-process-start`. Cada anotación puede sobrescribirlo **en ambas direcciones** con el enum `LogToggle`: `logStart = LogToggle.OFF` silencia una operación aunque el global esté encendido, y `logStart = LogToggle.ON` conserva el start de una operación crítica aunque el global esté apagado. Los logs de fin y error no tienen apagado global — se controlan solo por anotación (`logEnd`/`logError`). |
| `plataforma.observability.aspect.message-locale` | (sin default) | Locale con el que se resuelven las claves `startMessageKey`/`endMessageKey`/`errorMessageKey` contra `messages.properties`. Vacío = bundle base. **Nunca se usa el locale del request**: los logs son para operadores y dos requests con `Accept-Language` distinto no deben producir textos distintos para el mismo evento. El texto del bundle admite los mismos placeholders `{campo}` que un literal — ver [Logging con anotaciones](../guias/logging-con-anotaciones.md#el-texto-desde-messagesproperties). Dejar `spring.messages.always-use-message-format` en su default `false`: en `true`, Spring pasa el texto por `MessageFormat`, que exige un índice numérico entre llaves y no acepta un nombre. |
| `plataforma.observability.aspect.validate-interceptable` | `warn` | Reacción ante `@ObservedProcess` sobre métodos que Spring AOP no intercepta (privados, `static`, `final`): `warn` emite un WARN al arrancar por cada método afectado, `fail` aborta el arranque con `BeanCreationException`, `off` desactiva la validación. La self-invocation (`this.method()`) no es detectable estáticamente y queda fuera del alcance del validador. |

## `plataforma.observability.aspect.masking.*`

Masking de PII sobre los valores resueltos por `@ObservedField`.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.aspect.masking.replacement` | `*****` | String que reemplaza los tramos enmascarados por el motor. Un valor vacío o `null` se ignora y mantiene `*****`. No aplica al wrapper `SensitiveValue.of(...)`, cuyo reemplazo es la constante `*****` no configurable. |
| `plataforma.observability.aspect.masking.warn-when-missing` | `true` | Emite WARN al arrancar si no hay bundles activados ni patrones adicionales y hay al menos un `@ObservedProcess` en la aplicación. Silenciar con `false` cuando el consumer conscientemente no aplica masking. |
| `plataforma.observability.aspect.masking.extra-patterns` | `[]` | Lista de regex propios del consumer. Complementan los bundles. |
| `plataforma.observability.aspect.masking.presets.rut` | `false` | Activa el patrón para RUT chileno (formato `N.NNN.NNN-D` o `NNNNNNNN-D`). |
| `plataforma.observability.aspect.masking.presets.chilean-phone` | `false` | Activa el patrón para teléfono chileno: móviles con o sin prefijo, fijos solo con prefijo `+56`/`56`. Un fijo sin prefijo (8-9 dígitos pelados) no matchea — colisiona con folios; ese caso se cubre con `@PII` o `mask=true`. |
| `plataforma.observability.aspect.masking.presets.email` | `false` | Activa el patrón para email en formato genérico. |
| `plataforma.observability.aspect.masking.presets.credit-card` | `false` | Activa el patrón para tarjeta de crédito o débito: 15-19 dígitos con prefijo de emisor conocido (Visa, Mastercard, Amex, Discover), con o sin espacios o guiones. Una corrida arbitraria de dígitos sin prefijo no matchea — colisiona con epochs e IDs. |

El motor aplica todos los patterns activos en secuencia y reemplaza **solo el tramo matcheado** de cada valor (enmascarado parcial). Ver [Masking de PII](../funcionalidades/masking-pii.md).

**Aviso.** Un patrón mal escrito puede desactivar el masking de otros bundles o degradar performance. Probar el regex antes de habilitarlo en producción.

## `plataforma.observability.export.*`

Vigilancia del canal de exportación hacia el Collector.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.export.enabled` | `true` | Envuelve los `SpanExporter` y `LogRecordExporter` para observar el resultado real de cada envío. Con `false` no se registra estado, no se emite el WARN de cambio, no se publica el evento y el endpoint de diagnóstico no existe. |
| `plataforma.observability.export.failure-threshold` | `3` | Envíos seguidos fallidos de una señal antes de declararla inalcanzable. Con `1` se avisa al primer lote perdido, que suele ser ruido de red. |
| `plataforma.observability.export.probe-timeout-ms` | `1000` | Milisegundos que espera la sonda de `/actuator/otlp` cuando todavía no hay envíos registrados y hay que probar la conexión al vuelo. |

El endpoint `otlp` se publica agregándolo a `management.endpoints.web.exposure.include`, como cualquier endpoint distinto de `health`. Deliberadamente **no** es un `HealthIndicator` ni participa del readiness: un Collector caído no debe sacar pods de rotación. Detalle en [Saber si el Collector responde](../integracion/otlp.md#saber-si-el-collector-responde).

## Defaults de Actuator que pone el starter

| Property | Valor | Por qué |
|---|---|---|
| `management.endpoint.health.probes.enabled` | `true` | Crea los health groups `liveness` y `readiness`. Boot solo los activa cuando detecta Kubernetes o Cloud Foundry, de modo que sin esto las probes existen en el pod y no en local ni en CI. No agrega superficie: `/actuator/health` ya está expuesto por default y `show-details` sigue en `never`. |

Se aplica con la precedencia más baja posible: cualquier valor del consumer gana.

El starter **no** toca `management.endpoints.web.exposure.include`. Esa lista reemplaza en vez de sumar — un default del starter haría que el consumer pierda sin aviso lo que el starter puso al declarar la suya — y publicar endpoints de escritura como `loggers` depende de que el consumer haya separado `management.server.port`. Ver [Kubernetes](../integracion/kubernetes.md).

## `plataforma.observability.propagation.*`

Propagación de cabeceras hacia servicios salientes.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.propagation.feign-enabled` | `true` | Registra el `RequestInterceptor` de OpenFeign que agrega las cabeceras propagables del catálogo a cada llamada saliente. |
| `plataforma.observability.propagation.messaging-enabled` | `true` | Registra `PlataformaTextMapPropagator` y `MessagingPropagator` para productores y consumidores de mensajería. |

OpenFeign es el único cliente HTTP saliente con soporte del starter. Para `RestClient` y `WebClient`, Micrometer Tracing ya inyecta `traceparent` y `tracestate`; si un consumer necesita además las cabeceras del catálogo, agrega su propio interceptor leyendo el MDC.

## `plataforma.observability.metrics.*`

Tag global sobre las métricas del proceso.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.metrics.tag-service-name-enabled` | `true` | Registra un `MeterRegistryCustomizer` que agrega el tag `service.name` con el valor de `spring.application.name` (o `unknown` si no está definido) a todas las métricas del proceso. El nombre sigue la convención de resource attributes de OpenTelemetry. |
| `plataforma.observability.metrics.cardinality.mode` | `sanitize` | Guardrail de cardinalidad. `sanitize` remueve los tags cuyo nombre delata un identificador y deja pasar la métrica, con un WARN por métrica afectada. `warn` no toca nada y solo advierte (útil para diagnosticar en un servicio ya desplegado). `off` desactiva el guardrail. Un valor no reconocido cae al default `sanitize`. |
| `plataforma.observability.metrics.cardinality.forbidden-fragments` | lista del starter | Reemplaza por completo la lista de fragmentos de nombre que delatan un identificador. Default: `correlacion`, `correlation`, `traceid`, `spanid`, `requestid`, `sessionid`, `userid`, `uuid`, `idoperacion`, `operationid`, `nombrearchivo`, `filename`, `rut`, `email`, `telefono`, `tarjeta`, `timestamp`. La comparación ignora mayúsculas, guiones, puntos y underscores. |
| `plataforma.observability.metrics.cardinality.max-meters` | `-1` | Tope de métricas distintas que el proceso puede registrar. Superado el tope, las nuevas se descartan y la memoria del proceso deja de crecer. Red de último recurso ante una explosión que el filtro por nombre no alcance a detectar. `-1` desactiva el tope. |

## `plataforma.observability.logging.*`

Formato de la consola. El starter es dueño de la configuración de Logback: el formato se elige acá y no con `logging.structured.format.console` de Spring Boot, que solo actúa sobre la configuración default de Boot.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observability.logging.console` | (sin definir) | Formato de la consola. Sin definir o `human`, texto legible. `gcp-json`, JSON con la forma que Cloud Logging entiende al leer stdout. `ecs`, `logstash` y `gelf`, los formatos nativos de Boot. También acepta el nombre de clase de un `StructuredLogFormatter` propio. Un valor no reconocido cae al formato humano en vez de abortar el arranque. |
| `plataforma.observability.logging.gcp-project-id` | (sin definir) | Id de proyecto con el que se arma `logging.googleapis.com/trace` en el formato `gcp-json`. Se toma también de `spring.cloud.gcp.project-id` o de la variable de entorno `GOOGLE_CLOUD_PROJECT`. Sin id, la línea sale igual pero el log no queda vinculado a la traza. |

`gcp-json` es un formato de transición para servicios que todavía no tienen un OpenTelemetry Collector: da campos consultables sin appender propietario ni roles IAM de Logging en el pod. Cuando el Collector exista, se quita la property y el canal canónico vuelve a ser OTLP, sin cambios de código. Ver [Perfiles de Logback](perfiles-logback.md).

## Properties de Spring recomendadas

Son properties estándar de Spring Boot, no del starter. Sin ellas, algunas capacidades del starter no funcionan.

| Property | Recomendado | Efecto |
|---|---|---|
| `spring.application.name` | Nombre del servicio | Alimenta el resource attribute `service.name` y el tag `service.name` de las métricas. Sin este valor, todo aparece como `unknown`. |
| `spring.profiles.active` | Ver [Perfiles de Logback](perfiles-logback.md) | Selecciona qué appenders quedan en el root. Sin `local`, aplica la rama `!local`. El primer perfil activo también alimenta `deployment.environment.name` cuando el consumer no lo define. |
| `spring.task.execution.simple.context-propagation` | `true` | Restaura el MDC en el executor por defecto de `@Async`. Boot 3.4+. Para un `ThreadPoolTaskExecutor` propio, agregar `setTaskDecorator(new ContextPropagatingTaskDecorator())`. |
| `management.endpoint.health.probes.enabled` | `true` | Expone `/actuator/health/liveness` y `/actuator/health/readiness` para los probes de Kubernetes. Ver [Kubernetes](../integracion/kubernetes.md). |
| `management.otlp.logging.export.enabled` / `management.otlp.tracing.export.enabled` / `management.otlp.metrics.export.enabled` | según ambiente | Apagan la exportación OTLP por señal sin tocar perfiles ni XML. |

## Warnings frecuentes

- **`warn-ausente` de masking sin bundles.** Aparece cuando hay al menos un `@ObservedProcess` en la aplicación pero no hay masking. Activar un bundle, agregar un patrón adicional o anotar los campos personales con `@PII`.
- **Cambiar el `pattern` de una cabecera core.** Puede invalidar valores que antes pasaban. El valor descartado no llega al MDC y, si la cabecera autogenera, se reemplaza por uno nuevo.
- **`mask.active=true` sobre una cabecera propagable.** El arranque falla con `IllegalArgumentException`. Configura `propagate: false` o desactiva la máscara.
- **`excluded-paths` custom.** Reemplaza la lista completa. Si defines uno propio, incluir explícitamente las rutas de Actuator y Swagger para conservar el comportamiento default.

## Links relacionados

- [Perfiles de Logback](perfiles-logback.md).
- [Cabeceras HTTP y catálogo](../funcionalidades/cabeceras-http.md).
- [Masking de PII](../funcionalidades/masking-pii.md).
- [Propagación de salida](../funcionalidades/propagacion-salida.md).
- [Resource attributes de OpenTelemetry](resource-attributes.md).
