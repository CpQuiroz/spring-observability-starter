# ADR-002: Cabeceras explícitas del catálogo en lugar de W3C Baggage

Fecha: 2026-08-17
Estado: Accepted (implementada en `platform-observability-starter`)
Autores: Francisco Letterer
Stakeholders consultados: equipo de integraciones

## Contexto

OpenTelemetry define **W3C Baggage** como mecanismo estándar para propagar pares clave-valor de negocio junto al trace context: un solo header `baggage` transporta todos los valores, y el SDK los propaga automáticamente. Es la alternativa "de libro" al catálogo de cabeceras explícitas (`X-CORRELACION-ID`, `X-ID-EVENTO`, adicionales) que el starter implementa con un `TextMapPropagator` propio.

Las restricciones de la plataforma relevantes: Apigee actúa como gateway y necesita leer/generar la correlación en el borde; las queries de auditoría en Cloud Logging filtran por campo con nombre propio; los sistemas contraparte (proveedores y entidades externas) reciben y devuelven cabeceras HTTP planas y no hablan Baggage; y la correlación se persiste como columna en la capa de datos.

## Decisión

El contexto de negocio viaja en **cabeceras HTTP explícitas y atributos de mensaje con nombre propio**, gobernadas por el catálogo del starter. El starter implementa la propagación con el extension point estándar de OTel (`TextMapPropagator` propio, componible con el W3C de trazas), no con Baggage.

Baggage queda reservado al contexto *técnico efímero* si algún caso futuro lo amerita; nunca para la correlación de negocio.

## Consecuencias

### Positivas

- Apigee y cualquier intermediario leen y setean la correlación sin parsear el formato Baggage.
- Las contrapartes externas participan del contrato sin soporte OTel.
- Queries directas y legibles en Cloud Logging (`jsonPayload."X-CORRELACION-ID" = ...`).
- El catálogo aplica gobierno por cabecera: sanitización por patrón, autogeneración con prefijo, máscara para MDC — Baggage no ofrece validación ni gobierno por clave.
- Sin riesgo de fuga accidental: Baggage se propaga *todo, siempre, a todos los destinos* salvo configuración; el catálogo propaga solo lo marcado `propagate=true`.

### Negativas / tradeoffs aceptados

- Mantenimiento del `PlataformaTextMapPropagator` y el catálogo (mitigado: son ~200 líneas sobre el extension point sancionado por OTel).
- Cada cabecera nueva requiere alta en el catálogo (deliberado: eso ES el gobierno).
- Divergencia con la recomendación OTel "pura" para contexto de negocio — este ADR es la justificación citable.

### Restricciones operativas y deuda aceptada

- Optimizaciones que esta decisión veda: ninguna relevante; el overhead por request es la lectura de N cabeceras del catálogo.
- Impacto en objetivos de servicio: ninguno conocido.
- Deuda técnica que se acepta: si el ecosistema adoptara Baggage masivamente en el futuro, la migración exigiría período de doble emisión.

## Alternativas consideradas

| Alternativa | Pro | Contra | Por qué se descartó |
|---|---|---|---|
| W3C Baggage | Estándar OTel, propagación automática | Opaco para Apigee/contrapartes, sin gobierno por clave, riesgo de propagación indiscriminada, queries ilegibles | Las restricciones de borde y auditoría pesan más que la pureza del estándar |
| Baggage + cabeceras (híbrido) | Cubre ambos mundos | Doble fuente de verdad para el mismo dato, divergencia garantizada | La crítica central al ecosistema documental es la multiplicidad de convenciones; no se replica en el código |
| Solo `traceparent` (sin correlación de negocio) | Mínimo estándar | El trace ID no sobrevive fronteras batch ni sampling, y no es un identificador de negocio persistible | La auditoría exige correlación funcional estable e independiente del tracing |

## Verificación

- La correlación end-to-end funciona a través de Apigee, servicios y Pub/Sub en los primeros flujos integrados.
- Las queries de soporte en Cloud Logging usan un solo nombre de campo en todos los servicios.
- Revisión si OTel Baggage gana soporte de gobierno por clave (allowlists nativas) en el SDK Java.

## Referencias

- W3C Baggage — https://www.w3.org/TR/baggage/
- OTel context propagation — https://opentelemetry.io/docs/concepts/context-propagation/
- RFC 9110 (semántica HTTP; case-insensitivity aplicada en el catálogo)
- ADR-003 (nombre de las cabeceras)
