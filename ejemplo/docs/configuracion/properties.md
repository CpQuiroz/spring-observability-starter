[← Documentación](../README.md)

# Properties del starter

Referencia exhaustiva del namespace `plataforma.observabilidad.*`. Cada tabla lista la property, su default y el efecto de cambiar el valor. Los defaults salen de las clases `@ConfigurationProperties` del starter y del metadata JSON. No se documenta ninguna property inventada.

Para el detalle de perfiles de Logback (que también seleccionan qué appenders quedan en el root), ver [Perfiles de Logback](perfiles-logback.md).

## `plataforma.observabilidad.http.*`

Filtro HTTP de contexto y `ErrorAttributes` enriquecido.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.http.contexto-habilitado` | `true` | Registra `FiltroContextoObservabilidadHttp` que traslada las cabeceras del catálogo al MDC. Desactivar en servicios batch sin capa HTTP. |
| `plataforma.observabilidad.http.error-attributes-habilitado` | `true` | Registra un `ErrorAttributes` que agrega `traceId`, `spanId` y las cabeceras propagables al JSON de respuestas de error de Spring Boot. Un consumer que declara su propio bean `ErrorAttributes` gana sin conflicto (`@ConditionalOnMissingBean`). |
| `plataforma.observabilidad.http.rutas-excluidas` | `/actuator/**`, `/swagger-ui/**`, `/v3/api-docs/**` | Rutas donde el filtro HTTP del starter no actúa: probes y management de Actuator y documentación de API. Un valor propio reemplaza la lista completa; incluir estas rutas explícitamente si quieres conservar el comportamiento. |

**Aviso.** El starter no valida contratos HTTP ni responde 400 por cabeceras faltantes o inválidas. Un valor que no cumple el patrón de su cabecera simplemente se descarta (sanitización). La validación de contrato pertenece al gateway (Apigee) o a la aplicación.

## `plataforma.observabilidad.cabeceras.*`

Catálogo de cabeceras. Dos core (`correlacion`, `evento`) más una lista abierta de adicionales.

### `plataforma.observabilidad.cabeceras.correlacion.*`

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.cabeceras.correlacion.habilitada` | `true` | Con `false`, la cabecera sale del catálogo por completo. Ningún componente la lee, propaga ni autogenera. |
| `plataforma.observabilidad.cabeceras.correlacion.nombre` | `X-CORRELACION-ID` | Nombre del header HTTP y clave del MDC. Las búsquedas del catálogo son case-insensitive (RFC 9110); la propagación usa este nombre canónico. |
| `plataforma.observabilidad.cabeceras.correlacion.propagar` | `true` | El interceptor Feign y los propagadores de mensajería incluyen la cabecera en llamadas salientes. Incompatible con `mascara.activa=true`. |
| `plataforma.observabilidad.cabeceras.correlacion.autogenerar` | `true` | Con `false`, no autogenera aunque haya `autogenerar-prefijo` configurado. |
| `plataforma.observabilidad.cabeceras.correlacion.autogenerar-prefijo` | `CORR-` | Prefijo del valor autogenerado. El resultado es `prefijo + UUID v4`. |
| `plataforma.observabilidad.cabeceras.correlacion.patron` | `(?i)^CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$` | Regex que sanitiza el valor recibido. Un valor que no cumple el patrón se descarta — el request jamás se rechaza. Si `autogenerar=true`, se reemplaza por uno nuevo. |

Bloque `plataforma.observabilidad.cabeceras.correlacion.mascara.*` disponible con los mismos fields que la sección de máscaras (ver más abajo).

### `plataforma.observabilidad.cabeceras.evento.*`

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.cabeceras.evento.habilitada` | `true` | Con `false`, la cabecera sale del catálogo. |
| `plataforma.observabilidad.cabeceras.evento.nombre` | `X-ID-EVENTO` | Nombre del header HTTP y clave del MDC. |
| `plataforma.observabilidad.cabeceras.evento.propagar` | `true` | Se incluye en llamadas Feign y mensajes salientes. Incompatible con `mascara.activa=true`. |
| `plataforma.observabilidad.cabeceras.evento.patron` | `^[A-Z][A-Z0-9_]{0,127}$` | Regex que sanitiza el valor. Descarta cualquier valor que no sea `UPPER_SNAKE_CASE`. |

La cabecera `X-ID-EVENTO` no soporta autogeneración — el valor debe llegar del consumer o del código de negocio.

### `plataforma.observabilidad.cabeceras.adicionales[]`

Lista abierta de cabeceras que declara el consumer. Cada elemento acepta:

| Property | Default | Efecto |
|---|---|---|
| `nombre` | (sin default) | Obligatorio. Nombre del header HTTP y clave del MDC. No puede repetir (case-insensitive) el nombre de una core ni de otra adicional. |
| `propagar` | `true` | Se incluye en llamadas Feign y mensajes salientes. Incompatible con `mascara.activa=true`. |
| `patron` | (sin default) | Regex opcional que sanitiza el valor recibido. Un valor que no cumple se descarta. |
| `autogenerar-prefijo` | (sin default) | Con un valor definido, los puntos de entrada (filtro HTTP y propagador de mensajería) generan `prefijo + UUID` cuando la cabecera falta o no cumple el patrón. |
| `mascara.*` | Ver abajo | Política de masking del valor al escribirlo al MDC. |

Ejemplo:

```yaml
plataforma:
  observabilidad:
    cabeceras:
      adicionales:
        - nombre: X-TENANT-ID
          propagar: true
          patron: "^[a-z]{2,8}$"
        - nombre: X-CANAL
          propagar: true
          autogenerar-prefijo: CANAL-
```

**Aviso.** La lista `adicionales` se puede refrescar en runtime desde un config server. El catálogo se reconstruye en el siguiente refresh de propiedades. Un cambio en las core requiere reinicio.

### `plataforma.observabilidad.cabeceras.<cabecera>.mascara.*`

Masking configurable sobre el valor de una cabecera. Aplica a las core y a cada elemento de `adicionales`. El valor enmascarado existe solo en el MDC y los logs locales — jamás viaja.

| Property | Default | Efecto |
|---|---|---|
| `mascara.activa` | `false` | Con `true`, aplica la máscara antes de escribir el valor al MDC. Incompatible con `propagar=true`. |
| `mascara.patron` | (sin default) | Regex que identifica la porción del valor a enmascarar. Sin patrón, el valor completo se reemplaza. |
| `mascara.reemplazo` | (sin default; `*****` efectivo) | String que sustituye la porción capturada. Soporta backreferences (`$1`, `${nombre}`). |

**Invariantes fail-fast.** El catálogo valida al arrancar y lanza `IllegalArgumentException` si:

- Hay nombres duplicados en el catálogo (comparación case-insensitive, RFC 9110): una adicional no puede pisar una core ni a otra adicional.
- Una cabecera tiene `mascara.activa=true` y `propagar=true` a la vez: una cabecera enmascarada no debe viajar a otros servicios.
- El `patron` o el `mascara.patron` no compilan como regex, o el `mascara.reemplazo` usa backreferences que el patrón no define (`$3` con dos grupos, `${grupo}` inexistente, `$` o `\` colgantes).

## `plataforma.observabilidad.aspecto.*`

Aspecto de procesos observados.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.aspecto.habilitado` | `true` | Activa el aspecto `@ObservedProcess` y el motor de máscara. Con `false`, toda la instrumentación AOP del starter se apaga. |
| `plataforma.observabilidad.aspecto.log-start-habilitado` | `true` | Comportamiento global de `observed-process-start`. Cada anotación puede sobrescribirlo **en ambas direcciones** con el enum `ToggleLog`: `logStart = ToggleLog.OFF` silencia una operación aunque el global esté encendido, y `logStart = ToggleLog.ON` conserva el start de una operación crítica aunque el global esté apagado. Los logs de fin y error no tienen apagado global — se controlan solo por anotación (`logEnd`/`logError`). |
| `plataforma.observabilidad.aspecto.validar-interceptables` | `warn` | Reacción ante `@ObservedProcess` sobre métodos que Spring AOP no intercepta (privados, `static`, `final`): `warn` emite un WARN al arrancar por cada método afectado, `fail` aborta el arranque con `BeanCreationException`, `off` desactiva la validación. La self-invocation (`this.metodo()`) no es detectable estáticamente y queda fuera del alcance del validador. |

## `plataforma.observabilidad.aspecto.mascara.*`

Masking de PII sobre los valores resueltos por `@ObservedField`.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.aspecto.mascara.reemplazo` | `*****` | String que reemplaza los tramos enmascarados por el motor. Un valor vacío o `null` se ignora y mantiene `*****`. No aplica al wrapper `ValorSensible.of(...)`, cuyo reemplazo es la constante `*****` no configurable. |
| `plataforma.observabilidad.aspecto.mascara.warn-ausente` | `true` | Emite WARN al arrancar si no hay bundles activados ni patrones adicionales y hay al menos un `@ObservedProcess` en la aplicación. Silenciar con `false` cuando el consumer conscientemente no aplica masking. |
| `plataforma.observabilidad.aspecto.mascara.patrones-adicionales` | `[]` | Lista de regex propios del consumer. Complementan los bundles. |
| `plataforma.observabilidad.aspecto.mascara.bundles.rut-chileno` | `false` | Activa el patrón para RUT chileno (formato `N.NNN.NNN-D` o `NNNNNNNN-D`). |
| `plataforma.observabilidad.aspecto.mascara.bundles.telefono-chileno` | `false` | Activa el patrón para teléfono chileno: móviles con o sin prefijo, fijos solo con prefijo `+56`/`56`. Un fijo sin prefijo (8-9 dígitos pelados) no matchea — colisiona con folios; ese caso se cubre con `@PII` o `mask=true`. |
| `plataforma.observabilidad.aspecto.mascara.bundles.email` | `false` | Activa el patrón para email en formato genérico. |
| `plataforma.observabilidad.aspecto.mascara.bundles.tarjeta-credito` | `false` | Activa el patrón para tarjeta de crédito o débito: 15-19 dígitos con prefijo de emisor conocido (Visa, Mastercard, Amex, Discover), con o sin espacios o guiones. Una corrida arbitraria de dígitos sin prefijo no matchea — colisiona con epochs e IDs. |

El motor aplica todos los patterns activos en secuencia y reemplaza **solo el tramo matcheado** de cada valor (enmascarado parcial). Ver [Masking de PII](../funcionalidades/masking-pii.md).

**Aviso.** Un patrón mal escrito puede desactivar el masking de otros bundles o degradar performance. Probar el regex antes de habilitarlo en producción.

## `plataforma.observabilidad.propagacion.*`

Propagación de cabeceras hacia servicios salientes.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.propagacion.feign-habilitada` | `true` | Registra el `RequestInterceptor` de OpenFeign que agrega las cabeceras propagables del catálogo a cada llamada saliente. |
| `plataforma.observabilidad.propagacion.mensajeria-habilitada` | `true` | Registra `PropagadorPlataformaTextMap` y `PropagadorMensajeriaObservabilidad` para productores y consumidores de mensajería. |

OpenFeign es el único cliente HTTP saliente con soporte del starter. Para `RestClient` y `WebClient`, Micrometer Tracing ya inyecta `traceparent` y `tracestate`; si un consumer necesita además las cabeceras del catálogo, agrega su propio interceptor leyendo el MDC.

## `plataforma.observabilidad.metricas.*`

Tag global sobre las métricas del proceso.

| Property | Default | Efecto |
|---|---|---|
| `plataforma.observabilidad.metricas.tag-service-name-habilitado` | `true` | Registra un `MeterRegistryCustomizer` que agrega el tag `service.name` con el valor de `spring.application.name` (o `unknown` si no está definido) a todas las métricas del proceso. El nombre sigue la convención de resource attributes de OpenTelemetry. Requiere `spring-boot-starter-actuator` en runtime. |
| `plataforma.observabilidad.metricas.cardinalidad.modo` | `sanitizar` | Guardrail de cardinalidad. `sanitizar` remueve los tags cuyo nombre delata un identificador y deja pasar la métrica, con un WARN por métrica afectada. `warn` no toca nada y solo advierte (útil para diagnosticar en un servicio ya desplegado). `off` desactiva el guardrail. |
| `plataforma.observabilidad.metricas.cardinalidad.fragmentos-prohibidos` | lista del starter | Reemplaza por completo la lista de fragmentos de nombre que delatan un identificador. Default: `correlacion`, `correlation`, `traceid`, `spanid`, `requestid`, `sessionid`, `userid`, `uuid`, `idoperacion`, `operationid`, `nombrearchivo`, `filename`, `rut`, `email`, `telefono`, `tarjeta`, `timestamp`. La comparación ignora mayúsculas, guiones, puntos y underscores. |
| `plataforma.observabilidad.metricas.cardinalidad.max-metricas` | `-1` | Tope de métricas distintas que el proceso puede registrar. Superado el tope, las nuevas se descartan y la memoria del proceso deja de crecer. Red de último recurso ante una explosión que el filtro por nombre no alcance a detectar. `-1` desactiva el tope. |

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
- **Cambiar el `patron` de una cabecera core.** Puede invalidar valores que antes pasaban. El valor descartado no llega al MDC y, si la cabecera autogenera, se reemplaza por uno nuevo.
- **`mascara.activa=true` sobre una cabecera propagable.** El arranque falla con `IllegalArgumentException`. Configura `propagar: false` o desactiva la máscara.
- **`rutas-excluidas` custom.** Reemplaza la lista completa. Si defines uno propio, incluir explícitamente las rutas de Actuator y Swagger para conservar el comportamiento default.

## Links relacionados

- [Perfiles de Logback](perfiles-logback.md).
- [Cabeceras HTTP y catálogo](../funcionalidades/cabeceras-http.md).
- [Masking de PII](../funcionalidades/masking-pii.md).
- [Propagación de salida](../funcionalidades/propagacion-salida.md).
- [Resource attributes de OpenTelemetry](resource-attributes.md).
