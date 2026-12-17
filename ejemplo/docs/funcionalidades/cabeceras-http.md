[← Documentación](../README.md)

# Cabeceras HTTP y catálogo

Este documento explica cómo el starter maneja cabeceras HTTP de observabilidad: el catálogo de cabeceras, el filtro de contexto que actúa sobre cada request y las opciones de configuración.

## Qué es el catálogo

El `CatalogoCabeceras` es la fuente única de verdad para todo componente que lee o escribe cabeceras del ecosistema:

- El filtro HTTP de contexto (para escribirlas al MDC).
- El interceptor OpenFeign (para propagarlas en llamadas salientes).
- El propagador de mensajería (para adjuntarlas como atributos del mensaje).
- El `ErrorAttributes` enriquecido (para incluirlas en el body de errores).

Se construye a partir de `PropiedadesCabeceras` en el arranque. Un config server puede modificar la lista en runtime y el catálogo se recompila en el siguiente refresh.

**El catálogo no valida contratos.** Un valor con formato inválido se descarta (sanitización); el request jamás se rechaza por observabilidad. La validación de contrato pertenece al gateway (Apigee) o a la aplicación.

## Catálogo por defecto

El starter trae dos cabeceras core habilitadas. El consumer las ajusta o desactiva por property.

| Cabecera | Rol | Autogeneración |
|---|---|---|
| `X-CORRELACION-ID` | Identifica una llamada distribuida entre servicios de la plataforma. | `CORR-<UUID v4>` cuando no llega. |
| `X-ID-EVENTO` | Nombra la unidad de negocio (`UPPER_SNAKE_CASE`). | Sin autogeneración. Se hereda de `@ObservedProcess.idEvento` si el aspecto se ejecuta. |

Ambas se propagan por defecto (`propagar=true`).

## Pipeline de una request

```mermaid
flowchart TD
    A[Request HTTP entrante] --> B{Ruta excluida?}
    B -- si --> Z[Controller]
    B -- no --> C[FiltroContextoObservabilidadHttp]
    C --> D[Leer cabeceras del catalogo del request]
    D --> E{Cabecera valida?}
    E -- si --> F[Escribir al MDC + response header]
    E -- no + autogenera --> G[Generar prefijo-UUID]
    G --> F
    E -- no, sin autogeneracion --> H[Se descarta: no va al MDC]
    F --> M[Controller]
    H --> M
    M --> N[Response + cerrar MDC]
```

## `FiltroContextoObservabilidadHttp`

Filtro `OncePerRequestFilter` que actúa antes del controller. Es, junto con el propagador de mensajería, uno de los dos puntos de entrada donde se autogeneran cabeceras — el aspecto `@ObservedProcess` solo lee el MDC.

Responsabilidades:

1. Leer cada cabecera del catálogo desde el `HttpServletRequest`.
2. Sanitizar el valor contra el `patron` (regex) declarado en la cabecera. Un valor que no cumple el patrón se descarta.
3. Autogenerar cuando la cabecera define `autogenerar-prefijo` y el valor no vino o fue inválido.
4. Aplicar la máscara del catálogo (`mascara.*`) al valor antes de escribirlo al MDC.
5. Escribir las cabeceras al MDC via `ContextoObservabilidad.abrir(...)`.
6. Copiar las cabeceras **propagables** al header del response (una cabecera enmascarada nunca es propagable, así que jamás sale en el response).
7. Depositar una copia inmutable en `request.getAttribute(FiltroContextoObservabilidadHttp.ATRIBUTO_REQUEST_CABECERAS)` para que el `ErrorAttributes` enriquecido las lea aunque el MDC ya esté cerrado.
8. Restaurar el MDC previo al terminar la cadena (solo las claves que el filtro escribió; las ajenas no se tocan).

**Dispatch ASYNC.** El filtro se re-aplica en el dispatch ASYNC de Servlet (`DeferredResult`, `Callable`, SSE): el hilo del dispatch es distinto al del request original y su MDC arranca vacío. El re-dispatch reusa los atributos resueltos en el primer paso (via el request attribute del punto 7), así que la correlación no cambia y no se autogeneran valores nuevos.

Rutas excluidas por defecto: `/actuator/**` (health y loggers), `/swagger-ui/**`, `/v3/api-docs/**`, entre otras. Configurables via `plataforma.observabilidad.http.rutas-excluidas`.

Opt-out: `plataforma.observabilidad.http.contexto-habilitado: false`.

## Configuración vía properties

Namespace `plataforma.observabilidad.cabeceras.*`.

### Ajustar cabecera core

```yaml
plataforma:
  observabilidad:
    cabeceras:
      correlacion:
        habilitada: true                # con false, sale del catalogo
        nombre: X-CORRELACION-ID
        propagar: true
        autogenerar: true
        autogenerar-prefijo: CORR-
        patron: "(?i)^CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
      evento:
        habilitada: true
        nombre: X-ID-EVENTO
        propagar: true
        patron: "^[A-Z][A-Z0-9_]{0,127}$"
```

### Agregar cabecera adicional

Ejemplo: propagar el tenant en `srv-notificaciones`.

```yaml
plataforma:
  observabilidad:
    cabeceras:
      adicionales:
        - nombre: X-TENANT-ID
          propagar: true
          patron: "^[a-z]{2,10}$"
```

Efecto al reiniciar:

- El filtro de contexto lee `X-TENANT-ID` del request y sanitiza contra el regex.
- Un valor válido llega al MDC y aparece en los logs correlacionados de ese request.
- Un valor inválido o ausente simplemente no va al MDC (sin autogeneración configurada).
- El interceptor Feign propaga `X-TENANT-ID` en cada llamada saliente.
- El propagador de mensajería incluye la cabecera en los atributos del mensaje.

### Propiedades por cabecera

| Propiedad | Aplica | Efecto |
|---|---|---|
| `habilitada` | Core | Con `false`, la cabecera sale del catálogo por completo. |
| `nombre` | Core y adicionales | Nombre del header HTTP y clave del MDC. Las búsquedas del catálogo son case-insensitive (RFC 9110); la propagación usa este nombre canónico. |
| `propagar` | Core y adicionales | El interceptor Feign, el propagador de salida y `PropagadorPlataformaTextMap` la incluyen en llamadas salientes. Incompatible con `mascara.activa=true`. |
| `patron` | Core y adicionales | Regex opcional que sanitiza el valor recibido. Un valor que no cumple el patrón se descarta — jamás se rechaza el request. |
| `autogenerar-prefijo` | Correlación y adicionales | Prefijo del valor autogenerado (`prefijo + UUID`). Solo actúan los puntos de entrada: filtro HTTP y propagador de mensajería. |
| `autogenerar` | Solo correlación | Con `false`, no autogenera aunque haya prefijo. |
| `mascara.*` | Core y adicionales | Política de enmascaramiento del valor al escribirlo al MDC (`activa`, `patron`, `reemplazo`). El valor enmascarado nunca viaja. Ver [masking de PII](masking-pii.md). |

### Invariantes del catálogo (fail-fast)

El catálogo valida al construirse, en el arranque. Cualquier violación lanza `IllegalArgumentException` y el servicio no arranca:

- **Nombres duplicados prohibidos**, comparados case-insensitive (RFC 9110). Una cabecera adicional no puede pisar una core ni a otra adicional.
- **`mascara.activa=true` + `propagar=true` es incompatible.** Una cabecera enmascarada existe solo en el MDC local; no debe viajar a otros servicios. Configura `propagar: false` o desactiva la máscara.
- **Regex y reemplazos válidos.** El `patron` de la cabecera y el `mascara.patron` deben compilar, y el `mascara.reemplazo` debe ser aplicable (backreferences `$n` dentro del rango de grupos, `${nombre}` existente, sin `$` ni `\` colgantes). Sin esta validación el error explotaría por primera vez dentro del filtro, en caliente y por request.

## Combinaciones frecuentes

| Objetivo | Configuración |
|---|---|
| Autogenerar cuando el consumer no la provee. | `autogenerar-prefijo: X-`. |
| Sacar del scope de propagación. | `propagar: false`. |
| Aceptar solo un formato específico. | `patron: "^..."` (valor inválido se descarta). |
| Enmascarar el valor en los logs. | `mascara.activa: true` + `propagar: false`. |
| Desactivar una core que el servicio no necesita. | `habilitada: false`. |
| Rechazar requests sin la cabecera. | Fuera del alcance del starter: validar en el gateway (Apigee) o en la aplicación. |

## Casos borde

### Valor no cumple el patrón

El filtro de contexto descarta el valor y actúa como si la cabecera no hubiera llegado. Si la cabecera define `autogenerar-prefijo`, se genera un valor nuevo. Si no, no va al MDC.

### Valor con CR o LF

`DefinicionCabecera.esValido(...)` rechaza valores con retorno de carro o salto de línea. Previene HTTP response splitting.

### Valor mayor a 256 caracteres

Rechazado por `esValido(...)`. El filtro actúa como si la cabecera no hubiera llegado.

### Cabecera duplicada en `adicionales`

El catálogo lanza `IllegalArgumentException` durante el arranque. La comparación de nombres es case-insensitive: `x-tenant-id` y `X-TENANT-ID` son la misma cabecera.

### Cabecera adicional con el mismo nombre que una core

Idem: `IllegalArgumentException` al construir el catálogo, incluso con distinta capitalización. La cabecera adicional debe usar otro nombre o la core debe estar `habilitada: false`.

### Filtro no dispara en un endpoint

Verificar `plataforma.observabilidad.http.rutas-excluidas`. Los defaults excluyen rutas de infraestructura (`/actuator/**`, Swagger).

## Enlaces

- [Correlación y trace context](correlacion-y-trace.md)
- [Propagación de salida](propagacion-salida.md)
- [Error attributes enriquecidos](error-attributes.md)
- [Masking de PII](masking-pii.md)
