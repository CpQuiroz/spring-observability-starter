# ADR-004: Consola en texto plano + OTLP como canal canónico de logs (sin JSON en stdout, sin SDKs de backend)

Fecha: 2026-08-17
Estado: Accepted (implementada en `platform-observability-starter`)
Autores: Francisco Letterer
Stakeholders consultados: equipo de integraciones; pendiente formalizar con Infraestructura (Collector)

## Contexto

Coexistían tres pipelines de logs mandatados por distintos documentos del ecosistema: `LoggingAppender` de GCP directo a la API (con IAM por aplicación), encoder logstash JSON a stdout (con scraping del agente de nodo), y OTLP al OpenTelemetry Collector. Con los tres activos, cada log se ingesta dos o tres veces, ningún canal es el canónico, y la aplicación carga con SDKs y permisos de backend.

La arquitectura objetivo (brief de plataforma) fija la frontera de la aplicación en OTLP: el Collector — administrado por Infraestructura, con sus credenciales — transporta la telemetría a Cloud Logging/Monitoring/Trace.

## Decisión

1. **OTLP → OpenTelemetry Collector es el único canal de telemetría** (logs, métricas y trazas). La aplicación no incluye SDKs de backend ni necesita IAM de Logging/Monitoring/Trace.
2. **stdout emite texto plano legible por humanos** (pattern con timestamp, nivel, correlación del MDC, logger, mensaje y keyValuePairs). Es respaldo forense para `kubectl logs` y diagnóstico, no un pipeline de datos.
3. Los perfiles de Spring son **ambientes** (`local`, `dev`, `qa`, `prod`), no feature-toggles: `local` = solo consola; ambientes desplegados = consola + OTLP. Las señales se apagan con las properties estándar de Boot.

## Consecuencias

### Positivas

- Un solo canal canónico: se acaba la doble/triple ingesta y la ambigüedad de "cuál log es el bueno".
- Sin vendor lock-in en la aplicación: cambiar de backend es un cambio en el Collector, cero en los servicios.
- Sin IAM de telemetría por app: menos superficie de permisos que auditar.
- stdout legible reduce el tiempo de diagnóstico humano y sobrevive como evidencia si el pipeline OTLP falla.
- Quien necesite JSON en stdout puntualmente tiene `logging.structured.format.console=ecs` nativo de Boot ≥3.4, sin dependencias.

### Negativas / tradeoffs aceptados

- **La durabilidad de los logs depende del Collector**: el `BatchLogRecordProcessor` descarta bajo saturación (correcto: jamás bloquea negocio). Mitigación requerida de Infraestructura: queue persistente (`file_storage`) en el Collector.
- El agente de nodo de GKE/Cloud Run seguirá ingiriendo stdout como `textPayload` hasta que Infraestructura configure el exclusion filter en el Log Router (pedido formal pendiente); mientras tanto hay ingesta duplicada barata y acotada.
- El masking global de último recurso se traslada al redaction processor del Collector (pedido formal pendiente); la aplicación enmascara en origen.

### Restricciones operativas y deuda aceptada

- Optimizaciones que esta decisión veda: sampling agresivo head-based en la app (el default es `parentbased_always_on`; si el costo aprieta, la reducción se hace con tail-sampling en el Collector conservando el 100% de errores y latencias altas).
- Impacto en objetivos de servicio: garantía de entrega estricta de cada log individual bajo caída prolongada del Collector sin queue persistente — por eso la queue es requisito, no sugerencia.
- Deuda técnica que se acepta: dependencia operativa del Collector como componente crítico del path de auditoría.

## Alternativas consideradas

| Alternativa | Pro | Contra | Por qué se descartó |
|---|---|---|---|
| `LoggingAppender` GCP directo | Integración nativa, campos indexados | IAM por app, vendor lock-in, doble ingesta con scraping, API de Logging como dependencia runtime de cada pod | Contradice la frontera OTLP; en el ejemplo de referencia además dejaba a producción sin stdout |
| JSON logstash a stdout + scraping | Sin dependencia de red saliente | Acopla el formato al agente de nodo, dependencia de terceros, pipeline implícito no versionado | El scraping pasa a ser respaldo, no canal; JSON nativo de Boot cubre el caso puntual |
| Los tres canales como toggles composables | Flexibilidad por consumer | Doble/triple ingesta, matriz de 7 filas, ningún canal canónico — el estado que motivó este ADR | La flexibilidad era el problema, no la solución |

## Verificación

- Test de resiliencia: la aplicación opera con el Collector caído sin excepciones ni bloqueo del hilo de negocio, y la consola sigue emitiendo.
- Test e2e: las tres señales llegan a un Collector real con la correlación log↔trace intacta.
- Métricas de ingesta en Cloud Logging antes/después del exclusion filter (verificación del fin de la duplicación).
- Revisión a 90 días de producción: pérdida de logs observada vs. configuración de queue del Collector.

## Referencias

- OpenTelemetry Collector — https://opentelemetry.io/docs/collector/
- OTel Semantic Conventions (resource attributes) — https://opentelemetry.io/docs/specs/semconv/
- W3C Trace Context — https://www.w3.org/TR/trace-context/
- Spring Boot structured logging — https://docs.spring.io/spring-boot/reference/features/logging.html
- ADR-001, ADR-002, ADR-003
