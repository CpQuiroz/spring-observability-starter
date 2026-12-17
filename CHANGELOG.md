# Changelog

Formato: [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/). Versionado: [SemVer](https://semver.org/lang/es/).

## [Unreleased]

Primera versión del starter. Establece la observabilidad de los servicios de una plataforma de integraciones: OpenTelemetry sobre OTLP como único canal de telemetría, consola humana como respaldo forense, y un contrato de correlación común a todo el ecosistema. Las decisiones de diseño están registradas en `docs/adr/ADR-001` a `ADR-004`.

### Added

**Contexto y correlación**
- Catálogo de cabeceras configurable (`X-CORRELACION-ID`, `X-ID-EVENTO` y las adicionales del consumer) con sanitización por patrón, autogeneración con prefijo y máscara para el MDC. Búsquedas case-insensitive según RFC 9110.
- Tres adaptadores de entrada que abren contexto y autogeneran correlación: `FiltroContextoObservabilidadHttp` (HTTP, con soporte de dispatch asíncrono), `PropagadorMensajeriaObservabilidad` (mensajería) e `IniciadorContextoObservabilidad` (jobs agendados, triggers y runners, con `abrirNuevo` y `continuar`).
- Propagación de salida en OpenFeign: cabeceras del catálogo y trace context W3C, sin dependencias adicionales.
- Restauración quirúrgica del MDC: cada alcance devuelve solo las claves que escribió, sin tocar las de otros componentes.

**Instrumentación de negocio**
- `@ObservedProcess` y `@ObservedField` sobre la Observation API de Micrometer: una anotación produce los logs `observed-process-start/end/error`, la métrica `plataforma.observed.process` y el span OpenTelemetry.
- Toggles tri-estado `logStart`/`logEnd`/`logError`, umbral de lentitud `warnSobreMs` que promueve el fin a WARN, campos sobre `#result` y tres scopes de campo (`EVENT`, `CONTEXT`, `METRIC`).
- `ValidadorProcesosObservados`: detecta al arrancar las anotaciones sobre métodos que Spring AOP no puede interceptar.
- Plan de resolución cacheado por método: el parseo SpEL y las validaciones ocurren una vez, no por invocación.

**Datos personales**
- Masking en origen con enmascarado parcial: bundles para RUT, teléfono, email y tarjeta; anotación `@PII` sobre properties y parámetros; wrapper `ValorSensible.of(...)` para logs puntuales; y máscaras por cabecera del catálogo.

**Métricas**
- Tag global `service.name` y guardrail de cardinalidad que remueve los tags cuyo nombre delata un identificador, con modos `sanitizar`, `warn` y `off`.

**Salida**
- Pipeline OTLP para las tres señales con defaults de safety (sampling parent-based 1.0, propagación W3C, timeouts de 5 s, compresión gzip) y derivación automática de `deployment.environment.name` desde el perfil activo.
- Matriz de Logback de dos filas: `local` emite consola humana con color; los ambientes desplegados agregan OTLP.
- `ObservabilidadErrorAttributesCustomizer`: enriquece las respuestas de error con `traceId`, `spanId` y las cabeceras propagables.

**Documentación y ejemplo**
- Wiki completa (guía de instrumentación, conceptos, configuración, funcionalidades, integración y operación) sincronizada al GitHub Wiki.
- `ejemplo/`: dos servicios instrumentados que se llaman entre sí y un visor que recibe OTLP real y muestra traza, logs y métricas en vivo.
