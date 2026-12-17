# Documentación del starter `platform-observability-starter`

Guía de referencia para consumers del starter. Aquí vive todo lo detallado; el
[README principal](../README.md) tiene el abreboca y la sección de mantenimiento.

**Si estás empezando**, la puerta de entrada es
[De cero a observabilidad](guias/de-cero-a-observabilidad.md): un recorrido paso a paso desde una
aplicación Spring Boot vacía hasta las tres señales llegando al Collector.

## Índice

### Guías

Las cuatro páginas que cubren el camino completo. Cada paso dice qué se hace, por qué, y qué
resultado concreto se ve.

- [**De cero a observabilidad**](guias/de-cero-a-observabilidad.md) — de una aplicación vacía a
  logs correlacionados, métricas y trazas. Empezar aquí.
- [**Logging con anotaciones**](guias/logging-con-anotaciones.md) — `@ObservedProcess` y
  `@ObservedField`: los tres eventos, los toggles, los scopes, los mensajes de negocio, el
  masking y los casos en que la anotación no dispara.
- [**Métricas con anotaciones**](guias/metricas-con-anotaciones.md) — qué llega gratis,
  `plataforma.observed.process`, dimensiones sin escribir código, el guardrail de cardinalidad y
  métricas propias con Micrometer.
- [**Trazas con anotaciones**](guias/trazas-con-anotaciones.md) — el span de la anotación,
  propagación entre servicios, correlación con los logs y spans propios.

Complementos:

- [Guía de instrumentación](conceptos/guia-de-instrumentacion.md) — qué señal usar para qué
  pregunta y qué debe llevar cada una. El resumen conceptual detrás de las tres guías por señal.
- [Ejemplo ejecutable](https://github.com/CpQuiroz/spring-observability-starter/blob/main/ejemplo/README.md)
  — dos servicios instrumentados y un visor donde se ve, en vivo, la traza cruzando ambos, los
  logs correlacionados y las métricas. `cd ejemplo && gradle levantarEjemplo`.

### Conceptos base

- [MDC, correlación y trace context](conceptos/mdc-y-correlacion.md) — qué es cada cosa, cómo se
  relacionan, cómo viajan entre servicios.
- [Micrometer Observation](conceptos/micrometer-observation.md) — el modelo de observaciones
  detrás del aspecto y cómo se integra con OpenTelemetry.
- [Virtual Threads (Java 21)](conceptos/virtual-threads.md) — cómo el starter garantiza que el
  MDC no se ensucia entre hilos reciclados.

### Configuración

- [Perfiles de Logback](configuracion/perfiles-logback.md) — matriz de ambientes: `local`
  y `!local` (dev/qa/prod), y cómo apagar señales con properties de Boot.
- [Properties](configuracion/properties.md) — referencia exhaustiva del namespace
  `plataforma.observability.*`.
- [Resource attributes de OpenTelemetry](configuracion/resource-attributes.md) —
  `service.name`, `service.version`, `deployment.environment.name` y atributos custom.

### Funcionalidades

- [Cabeceras HTTP y catálogo](funcionalidades/cabeceras-http.md) — filtro de contexto,
  cabeceras adicionales, sanitización por patrón, propagación al MDC.
- [Correlación y trace context](funcionalidades/correlacion-y-trace.md) —
  `X-CORRELACION-ID`, `traceId`, `spanId`, propagación W3C.
- [Masking de PII](funcionalidades/masking-pii.md) — `@PII`, presets (RUT, teléfono, email,
  tarjeta), patrones custom, wrapper `SensitiveValue.of(...)`, máscaras por cabecera.
- [Error attributes enriquecidos](funcionalidades/error-attributes.md) — cómo agregar
  `traceId` y cabeceras al body de errores.
- [Propagación de salida](funcionalidades/propagacion-salida.md) — OpenFeign, mensajería,
  `@Async`.
- [Logging asíncrono](funcionalidades/logging-async.md) — `AsyncAppender` para la consola
  humana, cola del SDK para OTLP, `queueSize`, `neverBlock`, trade-offs.
- [Tag global `service.name` en métricas](funcionalidades/tag-service-name.md) —
  `MeterRegistryCustomizer` para filtrado por servicio con convención OpenTelemetry.

### Integración

- [OpenTelemetry (OTLP)](integracion/otlp.md) — canal canónico de telemetría, autoconfig de
  Boot, endpoints.
- [Kubernetes](integracion/kubernetes.md) — probes de Actuator, `management.server.port`,
  manifiestos esperados.

### Operación

- [Niveles de log](operacion/niveles-de-log.md) — INFO/WARN/ERROR/DEBUG y jerarquía de niveles.
- [Debug dinámico via Actuator](operacion/debug-dinamico.md) — protocolo de activación
  temporal, requisitos SRE.
- [Troubleshooting](operacion/troubleshooting.md) — casos comunes y cómo diagnosticarlos.

### Proyecto

- [Changelog](changelog.md) — qué trae cada versión.
- [Decisiones de arquitectura](adr/ADR-001-observation-api-en-vez-de-observed.md) — los cuatro
  ADR del starter.

## Cómo navegar

Cada archivo empieza con un breadcrumb `[← Documentación](../README.md)` para volver al
índice. Los enlaces cruzados usan rutas relativas (`../funcionalidades/masking-pii.md`).

## Cómo contribuir a la documentación

La wiki es para consumers del starter. La sección de mantenimiento (agregar propiedades,
extender el catálogo, escribir autoconfigs) vive en el
[README principal](../README.md#mantenimiento-del-starter).
