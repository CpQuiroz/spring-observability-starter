[← Documentación](../README.md)

# Cabeceras HTTP y catálogo

Este documento explica cómo el starter maneja cabeceras HTTP de observabilidad: el catálogo de cabeceras, el filtro de contexto que actúa sobre cada request y las opciones de configuración.

## Qué es el catálogo

El `HeaderCatalog` es la fuente única de verdad para todo componente que lee o escribe cabeceras del ecosistema:

- El filtro HTTP de contexto (para escribirlas al MDC).
- El interceptor OpenFeign (para propagarlas en llamadas salientes).
- El propagador de mensajería (para adjuntarlas como atributos del mensaje).
- El `ErrorAttributes` enriquecido (para incluirlas en el body de errores).

Se construye a partir de `HeaderProperties` en el arranque. Un config server puede modificar la lista en runtime y el catálogo se recompila en el siguiente refresh.

**El catálogo no valida contratos.** Un valor con formato inválido se descarta (sanitización); el request jamás se rechaza por observabilidad. La validación de contrato pertenece al gateway (Apigee) o a la aplicación.

## Catálogo por defecto

El starter trae dos cabeceras core habilitadas. El consumer las ajusta o desactiva por property.

| Cabecera | Rol | Autogeneración |
|---|---|---|
| `X-CORRELACION-ID` | Identifica una llamada distribuida entre servicios de la plataforma. | `CORR-<UUID v4>` cuando no llega. |
| `X-ID-EVENTO` | Nombra la unidad de negocio (`UPPER_SNAKE_CASE`). | Sin autogeneración. Se hereda de `@ObservedProcess.idEvento` si el aspecto se ejecuta. |

Ambas se propagan por defecto (`propagate=true`).

## Pipeline de una request

```mermaid
flowchart TD
    A[Request HTTP entrante] --> B{Ruta excluida?}
    B -- si --> Z[Controller]
    B -- no --> C[ObservabilityContextFilter]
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

## `ObservabilityContextFilter`

Filtro `OncePerRequestFilter` que actúa antes del controller. Es, junto con el propagador de mensajería, uno de los dos puntos de entrada donde se autogeneran cabeceras — el aspecto `@ObservedProcess` solo lee el MDC.

Responsabilidades:

1. Leer cada cabecera del catálogo desde el `HttpServletRequest`.
2. Sanitizar el valor contra el `pattern` (regex) declarado en la cabecera. Un valor que no cumple el patrón se descarta.
3. Autogenerar cuando la cabecera lo declara y el valor no vino o fue inválido, con el generador que esa cabecera tenga configurado.
4. Aplicar la máscara del catálogo (`mask.*`) al valor antes de escribirlo al MDC.
5. Escribir las cabeceras al MDC via `ObservabilityContext.open(...)`.
6. Copiar las cabeceras **propagables** al header del response (una cabecera enmascarada nunca es propagable, así que jamás sale en el response).
7. Depositar una copia inmutable en `request.getAttribute(ObservabilityContextFilter.ATRIBUTO_REQUEST_CABECERAS)` para que el `ErrorAttributes` enriquecido las lea aunque el MDC ya esté cerrado.
8. Restaurar el MDC previo al terminar la cadena (solo las claves que el filtro escribió; las ajenas no se tocan).

**Dispatch ASYNC.** El filtro se re-aplica en el dispatch ASYNC de Servlet (`DeferredResult`, `Callable`, SSE): el hilo del dispatch es distinto al del request original y su MDC arranca vacío. El re-dispatch reusa los atributos resueltos en el primer paso (via el request attribute del punto 7), así que la correlación no cambia y no se autogeneran valores nuevos.

Rutas excluidas por defecto: `/actuator/**` (health y loggers), `/swagger-ui/**`, `/v3/api-docs/**`, entre otras. Configurables via `plataforma.observability.http.excluded-paths`.

Opt-out: `plataforma.observability.http.context-enabled: false`.

## Configuración vía properties

Namespace `plataforma.observability.headers.*`.

### Ajustar cabecera core

```yaml
plataforma:
  observability:
    headers:
      correlation:
        enabled: true                # con false, sale del catalogo
        name: X-CORRELACION-ID
        propagate: true
        autogenerate: true
        autogenerate-prefix: CORR-
        pattern: "(?i)^CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
      event:
        enabled: true
        name: X-ID-EVENTO
        propagate: true
        pattern: "^[A-Z][A-Z0-9_]{0,127}$"
```

### Agregar cabecera adicional

Ejemplo: propagar el tenant en `srv-notificaciones`.

```yaml
plataforma:
  observability:
    headers:
      extra:
        - name: X-TENANT-ID
          propagate: true
          pattern: "^[a-z]{2,10}$"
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
| `enabled` | Core | Con `false`, la cabecera sale del catálogo por completo. |
| `name` | Core y adicionales | Nombre del header HTTP y clave del MDC. Las búsquedas del catálogo son case-insensitive (RFC 9110); la propagación usa este nombre canónico. |
| `propagate` | Core y adicionales | El interceptor Feign, el propagador de salida y `PlataformaTextMapPropagator` la incluyen en llamadas salientes. Incompatible con `mask.active=true`. |
| `pattern` | Core y adicionales | Regex opcional que sanitiza el valor recibido. Un valor que no cumple el patrón se descarta — jamás se rechaza el request. |
| `autogenerate` | Todas | Rellena la cabecera cuando no llega o el valor no cumple el patrón. Solo actúan los puntos de entrada: filtro HTTP y propagador de mensajería. En la correlación viene activado; en el resto hay que declararlo. En las adicionales, declarar `autogenerate-prefix` también lo activa. |
| `autogenerate-prefix` | Todas | Prefijo del valor que produce el generador por defecto (`prefijo + UUID`). |
| `required` | Todas | Deja constancia de que la cabecera debería llegar. Si no llega y no se autogenera, se emite un WARN una vez por proceso y el contexto continúa sin esa clave. **Nunca rechaza el request.** |
| `generator` | Todas | Nombre del bean `HeaderValueGenerator` que produce el valor autogenerado. Sin declarar, el default es prefijo más UUID. |
| `mask.*` | Core y adicionales | Política de enmascaramiento del valor al escribirlo al MDC (`active`, `pattern`, `replacement`). El valor enmascarado nunca viaja. Ver [masking de PII](masking-pii.md). |

### Invariantes del catálogo (fail-fast)

El catálogo valida al construirse, en el arranque. Cualquier violación lanza `IllegalArgumentException` y el servicio no arranca:

- **Nombres duplicados prohibidos**, comparados case-insensitive (RFC 9110). Una cabecera adicional no puede pisar una core ni a otra adicional.
- **`mask.active=true` + `propagate=true` es incompatible.** Una cabecera enmascarada existe solo en el MDC local; no debe viajar a otros servicios. Configura `propagate: false` o desactiva la máscara.
- **El generador declarado existe.** Una cabecera que referencia un `generator` sin un bean con ese nombre aborta el arranque: un error de tipeo dejaría la cabecera sin rellenar en silencio.
- **Regex y reemplazos válidos.** El `pattern` de la cabecera y el `mask.pattern` deben compilar, y el `mask.replacement` debe ser aplicable (backreferences `$n` dentro del rango de grupos, `${nombre}` existente, sin `$` ni `\` colgantes). Sin esta validación el error explotaría por primera vez dentro del filtro, en caliente y por request.

## Combinaciones frecuentes

| Objetivo | Configuración |
|---|---|
| Autogenerar cuando el consumer no la provee. | `autogenerate-prefix: X-`. |
| Autogenerar con una regla propia (correlativo, folio, formato de un tercero). | `autogenerate: true` + `generator: nombreDelBean`. |
| Dejar rastro de que falta, sin romper el request. | `required: true`. |
| Sacar del scope de propagación. | `propagate: false`. |
| Aceptar solo un formato específico. | `patron: "^..."` (valor inválido se descarta). |
| Enmascarar el valor en los logs. | `mask.active: true` + `propagate: false`. |
| Desactivar una core que el servicio no necesita. | `habilitada: false`. |
| Rechazar requests sin la cabecera. | Fuera del alcance del starter: validar en el gateway (Apigee) o en la aplicación. `required: true` deja constancia en el log, no rechaza. |

## Casos borde

### Valor no cumple el patrón

El filtro de contexto descarta el valor y actúa como si la cabecera no hubiera llegado. Si la cabecera autogenera, se produce un valor nuevo con su generador. Si no, no va al MDC — y si además está declarada `required`, queda un WARN.

### Valor con CR o LF

`HeaderDefinition.isValid(...)` rechaza valores con retorno de carro o salto de línea. Previene HTTP response splitting.

### Valor mayor a 256 caracteres

Rechazado por `isValid(...)`. El filtro actúa como si la cabecera no hubiera llegado.

### Cabecera duplicada en `extra`

El catálogo lanza `IllegalArgumentException` durante el arranque. La comparación de nombres es case-insensitive: `x-tenant-id` y `X-TENANT-ID` son la misma cabecera.

### Cabecera adicional con el mismo nombre que una core

Idem: `IllegalArgumentException` al construir el catálogo, incluso con distinta capitalización. La cabecera adicional debe usar otro nombre o la core debe estar `habilitada: false`.

### Filtro no dispara en un endpoint

Verificar `plataforma.observability.http.excluded-paths`. Los defaults excluyen rutas de infraestructura (`/actuator/**`, Swagger).

## Enlaces

- [Correlación y trace context](correlacion-y-trace.md)
- [Propagación de salida](propagacion-salida.md)
- [Error attributes enriquecidos](error-attributes.md)
- [Masking de PII](masking-pii.md)

## Generadores propios

El valor autogenerado por defecto es `prefijo + UUID v4`, que sirve para un identificador opaco. Cuando la regla del negocio es otra, el consumer expone un bean `HeaderValueGenerator` y lo referencia por nombre desde la cabecera:

```java
@Bean
HeaderValueGenerator generadorFolio(SecuenciadorFolios secuenciador) {
  return definition -> "FOL-" + secuenciador.siguiente();
}
```

```yaml
plataforma:
  observability:
    headers:
      extra:
        - name: X-ID-TRANSACCION
          required: true
          autogenerate: true
          generator: generadorFolio
```

Tres reglas del contrato:

- **El bean atiende todos los requests**, así que tiene que ser seguro para uso concurrente.
- **El valor devuelto pasa por las mismas reglas que uno recibido**: se descarta si está en blanco, si supera 256 caracteres, si trae CR o LF, o si no cumple el `pattern` declarado para esa cabecera. Un generador no puede saltarse el contrato de su propia cabecera, y si el valor se descarta la cabecera queda ausente.
- **Devolver `null` es válido** y significa "no aporto valor para este caso".

La firma recibe la `HeaderDefinition`, así que un mismo bean puede atender varias cabeceras y decidir según el nombre o el prefijo de cada una.
