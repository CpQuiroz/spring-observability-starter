# Documentación del starter `platform-observability-starter`

Guía de referencia para consumers del starter. Aquí vive todo lo detallado; el
[README principal](../README.md) tiene el abreboca y el quick start. Para agregar el starter
a un servicio nuevo, empezar por [USAGE.md](../USAGE.md) (tutorial lineal).

## Índice

### Empezar aquí

- [**Guía de instrumentación**](conceptos/guia-de-instrumentacion.md) — qué señal usar para qué
  pregunta, qué debe llevar cada una, cómo se hace con el starter y a qué página ir por el
  detalle. La página de entrada para instrumentar un servicio.
- [**Ejemplo ejecutable**](https://github.com/CpQuiroz/spring-observability-starter/blob/main/ejemplo/README.md)
  — dos servicios instrumentados y un visor donde se ve, en vivo, la traza cruzando ambos, los
  logs correlacionados y las métricas. `cd ejemplo && gradle levantarEjemplo`.

### Conceptos base

- [MDC, correlación y trace context](conceptos/mdc-y-correlacion.md) — qué es cada cosa, cómo se
  relacionan, cómo viajan entre servicios.
- [Micrometer Observation](conceptos/micrometer-observation.md) — el modelo de observaciones
  detrás del aspect y cómo se integra con OpenTelemetry.
- [Virtual Threads (Java 21)](conceptos/virtual-threads.md) — cómo el starter garantiza que el
  MDC no se ensucia entre pods reciclados.

### Configuración

- [Perfiles de Logback](configuracion/perfiles-logback.md) — matriz de ambientes: `local`
  y `!local` (dev/qa/prod), y cómo apagar señales con properties de Boot.
- [Properties](configuracion/properties.md) — referencia exhaustiva del namespace
  `plataforma.observabilidad.*`.
- [Resource attributes de OpenTelemetry](configuracion/resource-attributes.md) —
  `service.name`, `service.version`, `deployment.environment.name` y atributos custom.

### Funcionalidades

- [`@ObservedProcess` y `@ObservedField`](funcionalidades/observed-process.md) — aspect,
  SpEL, ejemplos completos, casos borde.
- [Cabeceras HTTP y catálogo](funcionalidades/cabeceras-http.md) — filtro de contexto,
  cabeceras adicionales, sanitización por patrón, propagación al MDC.
- [Correlación y trace context](funcionalidades/correlacion-y-trace.md) —
  `X-CORRELACION-ID`, `traceId`, `spanId`, propagación W3C.
- [Masking de PII](funcionalidades/masking-pii.md) — `@PII`, bundles (RUT, teléfono, email,
  tarjeta), patrones custom, wrapper `ValorSensible.of(...)`, máscaras por cabecera.
- [Error attributes enriquecidos](funcionalidades/error-attributes.md) — cómo agregar
  `traceId` y cabeceras al body de errores.
- [Propagación de salida](funcionalidades/propagacion-salida.md) — OpenFeign, mensajería,
  `@Async`.
- [Logging asíncrono](funcionalidades/logging-async.md) — `AsyncAppender` para la consola
  humana, queue del SDK para OTLP, `queueSize`, `neverBlock`, trade-offs.
- [Tag global `service.name` en métricas](funcionalidades/tag-service-name.md) —
  `MeterRegistryCustomizer` para filtrado por servicio con convención OpenTelemetry.
- [Métricas y trazas custom](funcionalidades/metricas-y-trazas-custom.md) — cómo declarar
  contadores de negocio y spans propios con Micrometer, reglas de cardinalidad, batch.

### Integración

- [OpenTelemetry (OTLP)](integracion/otlp.md) — canal canónico de telemetría, autoconfig de
  Boot, endpoints.
- [Kubernetes](integracion/kubernetes.md) — probes de Actuator, `management.server.port`,
  manifests esperados.

### Operación

- [Niveles de log](operacion/niveles-de-log.md) — INFO/WARN/ERROR/DEBUG y jerarquía de niveles.
- [Debug dinámico via Actuator](operacion/debug-dinamico.md) — protocolo de activación
  temporal, requisitos SRE.
- [Troubleshooting](operacion/troubleshooting.md) — casos comunes y cómo diagnosticarlos.

## Cómo navegar

Cada archivo empieza con un breadcrumb `[← Documentación](../README.md)` para volver al
índice. Los enlaces cruzados usan rutas relativas (`../funcionalidades/masking-pii.md`).

## Cómo contribuir a la documentación

La wiki es para consumers del starter. La sección de mantenimiento (agregar propiedades,
extender el catálogo, escribir autoconfigs) vive en el
[README principal](../README.md#mantenimiento-del-starter).
