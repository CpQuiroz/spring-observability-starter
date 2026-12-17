# ADR-003: Conservar el prefijo `X-` en las cabeceras de correlación (desviación consciente de RFC 6648)

Fecha: 2026-08-17
Estado: Accepted (implementada en `platform-observability-starter`)
Autores: Francisco Letterer
Stakeholders consultados: equipo de integraciones

## Contexto

RFC 6648 (2012) deprecó la convención de prefijar con `X-` los headers no estándar: el prefijo no aporta semántica y complica la eventual estandarización de un header. Un diseño desde cero usaría `Plataforma-Correlacion-Id` o similar.

Sin embargo, `X-CORRELACION-ID` y `X-ID-EVENTO` ya son el contrato externo operativo del ecosistema: los conocen Apigee, los servicios existentes, las queries de Cloud Logging guardadas por soporte, la capa de tracking y la documentación de contrapartes. Es, de hecho, **la única convención de observabilidad que hoy funciona transversalmente** en el ecosistema.

## Decisión

Las cabeceras del catálogo conservan sus nombres actuales con prefijo `X-`. La desviación de RFC 6648 es deliberada y este ADR es su registro: **continuidad operativa sobre pureza de RFC**.

El nombre es además configurable por catálogo (`plataforma.observabilidad.cabeceras.correlacion.nombre`), así que un renombre futuro coordinado es un cambio de configuración, no de código.

## Consecuencias

### Positivas

- Cero migración: gateway, servicios, queries y contrapartes siguen funcionando sin tocar nada.
- Un solo nombre transversal — exactamente lo que las propuestas documentales del ecosistema no lograron (coexisten `X-Correlation-Id`, `correlationId`, `plataforma_correlation_id` en distintos documentos).
- La crítica "violas la RFC 6648" queda respondida por adelantado con decisión registrada y camino de salida configurado.

### Negativas / tradeoffs aceptados

- Se perpetúa una convención deprecada por IETF (aceptado: la RFC misma reconoce que el costo de renombrar headers desplegados suele superar el beneficio).
- La proyección del nombre a otras capas requiere adaptación (columna `plataforma_correlation_id` en SQL/BigQuery por restricciones de naming — declarada explícitamente como proyección del mismo valor).

### Restricciones operativas y deuda aceptada

- Optimizaciones que esta decisión veda: ninguna.
- Impacto en objetivos de servicio: ninguno.
- Deuda técnica que se acepta: un eventual renombre a header sin prefijo exigirá período de doble lectura (aceptar ambos nombres en entrada) coordinado con Apigee y contrapartes.

## Alternativas consideradas

| Alternativa | Pro | Contra | Por qué se descartó |
|---|---|---|---|
| Renombrar a `Plataforma-Correlacion-Id` | Conforme a RFC 6648 | Rompe el único contrato transversal vivo; migración simultánea de gateway, servicios, queries y contrapartes | Costo operativo total por beneficio puramente estético |
| Doble emisión (viejo + nuevo) | Migración gradual | Duplica cabeceras en cada request y query durante meses; dos nombres = la enfermedad documental que se está erradicando | Complejidad sin demanda real |
| `baggage` W3C | Estándar | Ver ADR-002 | Descartado en ADR-002 |

## Verificación

- Ninguna query guardada ni integración de contraparte requiere cambios tras la adopción del starter.
- Si en el futuro se decide el renombre, este ADR se marca `Superseded` y el cambio se ejecuta vía configuración del catálogo con doble lectura temporal.

## Referencias

- RFC 6648 — Deprecating the "X-" Prefix — https://www.rfc-editor.org/rfc/rfc6648
- RFC 9110 — HTTP Semantics
- ADR-002 (por qué cabeceras explícitas)
