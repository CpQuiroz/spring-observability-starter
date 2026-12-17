# ADR-001: Anotación propia `@ObservedProcess` sobre Micrometer Observation API en lugar de `@Observed`

Fecha: 2026-08-17
Estado: Accepted (implementada en `platform-observability-starter`)
Autores: Francisco Letterer
Stakeholders consultados: equipo de integraciones

## Contexto

Micrometer trae de fábrica la anotación `@Observed` con su `ObservedAspect`: anotar un método produce una `Observation` que genera métrica de duración y span OpenTelemetry. El starter de observabilidad necesita instrumentar métodos de negocio y una pregunta obligada de cualquier revisión es por qué no se usa la anotación estándar en vez de mantener una propia (`@ObservedProcess`/`@ObservedField`).

El requisito de la plataforma excede lo que `@Observed` ofrece: los procesos de negocio exigen campos de negocio resueltos desde los argumentos (`X-ID-PROCESO`, montos, archivos), contrato con el MDC corporativo, y enmascaramiento de datos personales (Ley 19.628) antes de que cualquier valor llegue a un log.

## Decisión

El starter define `@ObservedProcess`/`@ObservedField` propias, construidas **sobre** la Observation API de Micrometer: el aspecto envuelve el método con una `Observation` y no loguea; un `ObservationHandler` propio emite los logs. El chasis es estándar; la semántica de eventos es propia.

Lo que la anotación propia agrega y `@Observed` no tiene:

1. **Campos por SpEL sobre los argumentos** (`@ObservedField(expression = "#request.idProceso")`), con validación de nombres y valores.
2. **Contrato con el MDC del catálogo**: los campos con `scope = CONTEXT` entran al MDC durante la ejecución y se restauran al salir.
3. **Enmascaramiento en origen**: cada valor resuelto pasa por el motor de máscara (bundles RUT/teléfono/email/tarjeta, anotación `@PII`, `mask=true`).
4. **Semántica de eventos configurable** (heredada de la librería `logged`): toggles por evento start/end/error, promoción a WARN por umbral de duración, logger de la clase interceptada, origen de error filtrado al primer frame de aplicación.

## Consecuencias

### Positivas

- Una sola instrumentación produce logs + métrica + span (`plataforma.observed.process`), igual que `@Observed`.
- El extension point estándar se conserva: cualquier `ObservationHandler` del consumer recibe los mismos eventos.
- Testeable con `TestObservationRegistry` sin capturar appenders.
- La semántica de la plataforma (campos, MDC, masking) vive en un solo lugar auditado, no en cada servicio.

### Negativas / tradeoffs aceptados

- Anotación no estándar: un dev que llega de otro proyecto Spring debe aprender `@ObservedProcess` (mitigado: la wiki del starter documenta el mapeo mental desde `@Observed`).
- Mantenimiento propio del aspecto y el handler.
- Comparte las limitaciones de Spring AOP de toda anotación proxy-based (`@Transactional`, `@Cacheable`): no intercepta métodos privados ni self-invocation. Se mitiga con validación al arranque (WARN ante anotaciones no interceptables) y regla ArchUnit; no se adopta AspectJ weaving (javaagent en la imagen y doble modelo AOP no se justifican para operaciones de negocio, que son públicas por diseño hexagonal).

### Restricciones operativas y deuda aceptada

- Optimizaciones que esta decisión veda: instrumentar métodos privados o hot-paths internos con la anotación (usar instrumentación manual de Micrometer si un perfil lo exige).
- Impacto en objetivos de servicio: ninguno conocido; el costo del aspecto se acota con cache del plan por `Method` (parseo SpEL y reflexión una sola vez).
- Deuda técnica que se acepta: mantener paridad conceptual con la evolución de la Observation API de Micrometer en cada upgrade de Boot.

## Alternativas consideradas

| Alternativa | Pro | Contra | Por qué se descartó |
|---|---|---|---|
| `@Observed` de Micrometer | Estándar, cero código propio | Sin campos SpEL, sin contrato MDC, sin masking | No cubre los requisitos de la plataforma; cada servicio reimplementaría lo que falta |
| `@Observed` + convenciones por servicio | Estándar | La semántica de la plataforma queda copiada y divergente en cada repo | Es exactamente el problema que el starter existe para eliminar |
| Aspecto de logging directo (estilo `logged` puro) | Semántica rica de eventos | Pierde métrica y span gratuitos; sin extension point de handlers | Regresión a "librería de logging" cuando el objetivo son las tres señales |
| Depender de `io.github.darkona:logged` | Reutiliza código probado | Motor orientado a logging, no a Observation; acoplamiento a librería externa para semántica corporativa | Se portan sus patrones (con crédito), no su motor |

## Verificación

- Los tests del starter demuestran que una anotación produce las tres señales.
- La adopción en los primeros consumers no requiere instrumentación manual adicional para los casos de uso estándar.
- Revisión al primer upgrade mayor de Spring Boot: costo real de mantener el aspecto vs. lo que `@Observed` haya incorporado.

## Referencias

- Micrometer Observation API — https://docs.micrometer.io/micrometer/reference/observation.html
- `logged` (origen de la semántica de eventos) — https://github.com/darkona/logged
- ADR-002 (cabeceras explícitas), ADR-004 (pipeline de salida)
