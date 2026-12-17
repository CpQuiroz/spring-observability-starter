[← Documentación](README.md)

# Changelog

Formato: [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/). Versionado: [SemVer](https://semver.org/lang/es/).

## [Unreleased]

Primera versión del starter. Establece la observabilidad de los servicios de una plataforma de integraciones: OpenTelemetry sobre OTLP como único canal de telemetría, consola humana como respaldo forense, y un contrato de correlación común a todo el ecosistema. Las decisiones de diseño están registradas en `docs/adr/ADR-001` a `ADR-004`.

### Added

**Contexto y correlación**
- Catálogo de cabeceras configurable (`X-CORRELACION-ID`, `X-ID-EVENTO` y las adicionales del consumer) con sanitización por patrón, autogeneración con prefijo y máscara para el MDC. Búsquedas case-insensitive según RFC 9110.
- Cualquier cabecera del catálogo declara con el mismo vocabulario si es `required`, si se autogenera y qué bean `HeaderValueGenerator` produce su valor. El default es prefijo más UUID; un consumer con una regla propia — un correlativo, un folio de un secuenciador, el formato de un tercero — expone su bean y lo referencia por nombre. El valor generado pasa por las mismas reglas que uno recibido, así que un generador no puede saltarse el patrón de su cabecera. Una cabecera obligatoria ausente deja un WARN y el contexto continúa: la capa de observabilidad observa, no rechaza el trabajo.
- Tres adaptadores de entrada que abren contexto y autogeneran correlación: `ObservabilityContextFilter` (HTTP, con soporte de dispatch asíncrono), `MessagingPropagator` (mensajería) e `Observability` (jobs agendados, triggers y runners, con `openNew` y `continueFrom`).
- Propagación de salida en OpenFeign: cabeceras del catálogo y trace context W3C, sin dependencias adicionales.
- Restauración quirúrgica del MDC: cada alcance devuelve solo las claves que escribió, sin tocar las de otros componentes.

**Instrumentación de negocio**
- `@ObservedProcess` y `@ObservedField` sobre la Observation API de Micrometer: una anotación produce los logs `observed-process-start/end/error`, la métrica `plataforma.observed.process` y el span OpenTelemetry.
- Toggles tri-estado `logStart`/`logEnd`/`logError`, umbral de lentitud `warnOverMs` que promueve el fin a WARN, campos sobre `#result` y tres scopes de campo (`EVENT`, `CONTEXT`, `METRIC`).
- Mensajes de negocio por evento (`startMessage`, `endMessage`, `errorMessage`) con placeholders `{nombre}` que se resuelven contra los campos que ese evento ya lleva — incluidos `durationMs` y los de `#result` — y modo `APPEND` o `REPLACE` frente al literal del evento. El valor que llega al texto es el que ya pasó por la política de campos y por el masking, así que el mensaje no es una vía de escape para un dato personal.
- El texto de cada evento tambien puede vivir en `messages.properties` (`startMessageKey`, `endMessageKey`, `errorMessageKey`), con los mismos placeholders. La resolucion usa un locale fijo y no el del request: dos peticiones no deben producir textos distintos para el mismo evento.
- `ObservedProcessValidator`: detecta al arrancar las anotaciones sobre métodos que Spring AOP no puede interceptar.
- Plan de resolución cacheado por método: el parseo SpEL, las validaciones y el chequeo de los placeholders ocurren una vez, no por invocación.

**Datos personales**
- Masking en origen con enmascarado parcial: presets para RUT, teléfono, email y tarjeta; anotación `@PII` sobre properties y parámetros; wrapper `SensitiveValue.of(...)` para logs puntuales; y máscaras por cabecera del catálogo.
- Un parámetro anotado con `@PII` cubre todo lo que sale de él (`#solicitud.rut`, `#solicitud.datos.direccion`), de modo que un DTO de otro módulo se puede marcar como sensible sin modificarlo.

**Métricas**
- Tag global `service.name` y guardrail de cardinalidad que remueve los tags cuyo nombre delata un identificador, con modos `sanitize`, `warn` y `off`.

**Salida**
- Pipeline OTLP para las tres señales con defaults de safety (sampling parent-based 1.0, propagación W3C, timeouts de 5 s, compresión gzip) y derivación automática de `deployment.environment.name` desde el perfil activo.
- Matriz de Logback de dos filas: `local` emite consola humana con color; los ambientes desplegados agregan OTLP.
- Formato de consola configurable por property (`plataforma.observability.logging.console`): texto humano, `gcp-json`, o los formatos estructurados nativos de Boot. El valor `gcp-json` emite JSON con la forma que Cloud Logging entiende al leer stdout, para servicios que todavía no tienen un Collector al que exportar; quitar la property devuelve el canal canónico a OTLP sin cambios de código.
- Vigilancia del canal hacia el Collector: el starter envuelve los `SpanExporter` y `LogRecordExporter` y observa el resultado real de cada envío. Una caída produce un WARN por consola —solo en el cambio de estado, no por lote fallido—, un `OtlpExportStateChangedEvent` para enganchar un aviso externo, y el endpoint `/actuator/otlp` para preguntar si la aplicación está llegando. Nada de esto participa del readiness: un Collector caído no debe sacar pods de rotación. Las métricas quedan fuera del alcance porque las exporta Micrometer y no pasan por el SDK.
- Health groups `liveness` y `readiness` activados por default, con la precedencia más baja. Boot solo los enciende al detectar Kubernetes, de modo que sin esto las probes existen en el pod y no en local ni en CI. La lista de exposición de Actuator sigue siendo del consumer: reemplaza en vez de sumar, y publicar endpoints de escritura como `loggers` depende de que el puerto de management esté separado.
- `ErrorAttributesCustomizer`: enriquece las respuestas de error con `traceId`, `spanId` y las cabeceras propagables.

**Documentación y ejemplo**
- Cuatro guías que cubren el camino completo: **De cero a observabilidad** lleva de una aplicación Spring Boot vacía a las tres señales llegando al Collector, y una página por señal (logging, métricas, trazas) detalla cada anotación con su resultado concreto.
- Wiki completa (conceptos, configuración, funcionalidades, integración y operación) sincronizada al GitHub Wiki. El único documento en la raíz del repositorio es el README; el resto vive en `docs/` y por lo tanto en la wiki.
- `ejemplo/`: dos servicios instrumentados que se llaman entre sí y un visor que recibe OTLP real y muestra traza, logs y métricas en vivo.
