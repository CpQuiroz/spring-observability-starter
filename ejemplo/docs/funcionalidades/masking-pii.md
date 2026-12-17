[← Documentación](../README.md)

# Masking de PII

Este documento describe las capas de enmascaramiento de datos personales que ofrece el starter, cuándo aplica cada una y cómo combinarlas.

## Qué protege

El masking ocurre **en origen**: sobre los valores que resuelve el aspecto via `@ObservedField`, sobre los valores que el consumer marca explícitamente en sus logs (`ValorSensible.of(...)`) y sobre las cabeceras del catálogo al escribirlas al MDC. Cuando el consumer marca el valor (`mask = true`, `@PII`, `ValorSensible.of(...)`), el reemplazo es completo. Cuando un bundle o un patrón adicional matchea, el motor reemplaza **solo el tramo matcheado** (enmascarado parcial): `"Proceso 12.345.678-9 finalizado"` queda `"Proceso ***** finalizado"` — el resto del contenido se conserva.

Los tipos del sistema de masking viven en el paquete `io.github.cpquiroz.observability.mascara`: `MotorMascara`, `BundleMascara`, `@PII` y `ValorSensible`.

No protege el contenido del body de la request ni del response — eso queda fuera del alcance del starter. La red de seguridad global sobre todo lo que sale del cluster es un redaction processor en el OpenTelemetry Collector, responsabilidad de infra.

## Las cuatro capas de precedencia del aspecto

El aspecto y el motor de masking evalúan en este orden. Las capas 1 y 2 reemplazan el valor completo y cortan la evaluación; las capas 3 y 4 son el motor: aplica **todos** los patterns activos en secuencia y cada uno reemplaza solo los tramos que matchea (un valor puede contener más de un tipo de dato sensible).

```mermaid
flowchart TD
    A[Valor resuelto por @ObservedField] --> B{mask=true explicito?}
    B -- si --> Z[Reemplazo completo *****]
    B -- no --> C{Target tiene @PII duck-type?}
    C -- si --> Z
    C -- no --> D[MotorMascara: bundles activos y patrones adicionales en secuencia]
    D --> E{Algun pattern matchea?}
    E -- si --> F[Reemplaza solo los tramos matcheados]
    E -- no --> G[Valor original]
```

Fuente: `ResolvedorAtributos.aplicarMascara(...)` y `MotorMascara.enmascarar(...)`.

| Capa | Cómo se activa | Alcance | Reemplazo |
|---|---|---|---|
| 1. `mask = true` explícito | `@ObservedField(mask = true, ...)` | Ese field. | Completo. |
| 2. `@PII` en el modelo o parámetro | Anotación sobre la property o el parámetro target | Cualquier field que apunta a ese target. | Completo. |
| 3. Bundles | `plataforma.observabilidad.aspecto.mascara.bundles.*` | Todos los fields del proceso. | Parcial (tramo matcheado). |
| 4. Patrones adicionales | `plataforma.observabilidad.aspecto.mascara.patrones-adicionales` | Todos los fields del proceso. | Parcial (tramo matcheado). |

Capas aparte, fuera del aspecto: `ValorSensible.of(...)` como wrapper explícito en logs custom, y las máscaras por cabecera del catálogo (ver más abajo).

## Capa 1: `mask = true` en `@ObservedField`

Marca puntual sin depender del guardrail global. El valor pasa directo al reemplazo, sin evaluar patrones ni bundles.

```java
@ObservedProcess(operacion = "CONSULTA_CLIENTE", fields = {
    @ObservedField(name = "rut",        expression = "#request.rut",    mask = true),
    @ObservedField(name = "clienteId",  expression = "#request.id"),
})
public Cliente consultar(ConsultaRequest request) { ... }
```

Log: `rut=***** clienteId=CLI-42`.

## Capa 2: `@PII` con duck typing

Anotación sobre la property del DTO o sobre un parámetro directo del método. El aspecto detecta la anotación en `ResolvedorAtributos` via `DetectorPii` y enmascara automáticamente.

```java
public record ClienteRequest(
    String clienteId,
    @PII String nombre,
    @PII String apellido,
    @PII Direccion direccion) {}

@ObservedProcess(operacion = "CONSULTA_CLIENTE", fields = {
    @ObservedField(name = "nombre",    expression = "#request.nombre"),     // enmascara
    @ObservedField(name = "clienteId", expression = "#request.clienteId"),  // no enmascara
})
public Cliente consultar(ClienteRequest request) { ... }
```

También funciona sobre parámetros directos, sin necesidad de DTO:

```java
@ObservedProcess(operacion = "CONSULTA_RUT", fields = {
    @ObservedField(name = "rut", expression = "#rut"),  // enmascara auto
})
public void consultar(@PII String rut) { ... }
```

**Duck typing.** El aspecto no compara contra el tipo `io.github.cpquiroz.observability.mascara.PII`. Compara el `getSimpleName()` de la anotación y matchea si es exactamente `PII`. Cualquier anotación llamada `PII` en cualquier package funciona. El consumer puede seguir usando la suya propia si ya la tiene.

**Alcance limitado.** El detector solo procesa una variable de parámetro (`#rut`) o un path simple (`#arg.prop`, `#arg.prop.subprop`). Para expresiones con selección, proyección o llamadas a método (`#items.?[activo].nombre`), el detector devuelve `false` y no aplica auto-detect. Usar `mask = true` explícito en esos casos.

## Capa 3: Bundles

Cuatro bundles hardcoded con patrones deterministas. Se activan por boolean para autocompletado en IntelliJ.

```yaml
plataforma:
  observabilidad:
    aspecto:
      mascara:
        bundles:
          rut-chileno: true
          telefono-chileno: true
          email: true
          tarjeta-credito: false
```

| Bundle | Matchea | No matchea (a propósito) |
|---|---|---|
| `rut-chileno` | `12.345.678-9`, `12345678-9`, con `k`/`K` como DV. | — |
| `telefono-chileno` | Móviles con o sin prefijo (`+56 9 XXXX XXXX`, `9XXXXXXXX`) y fijos **solo con prefijo `+56`/`56`** (`+56 2 2XXX XXXX`), con variantes de espacios/guiones. | Un fijo sin prefijo (8-9 dígitos pelados): colisiona con folios e IDs internos. |
| `email` | `usuario@dominio.tld`. | — |
| `tarjeta-credito` | 15 a 19 dígitos **con prefijo de emisor conocido** (Visa, Mastercard, Amex, Discover), con o sin espacios/guiones. Sin validación Luhn — es formato, no semántica. | Una corrida arbitraria de dígitos sin prefijo de emisor: colisiona con timestamps epoch e IDs de mensajería. |

**Precisión sobre cobertura.** Los patterns priorizan no producir falsos positivos: un falso positivo destruye información operativa (folios, IDs, montos enmascarados por error), mientras que el falso negativo tiene respaldo — `@PII` en el modelo o parámetro, `mask = true` explícito y el redaction processor del Collector. Los patrones se pueden ajustar en versiones futuras sin que el consumer cambie la configuración.

Cualquier valor resuelto por `@ObservedField` que matchee un bundle activo se enmascara — el motor reemplaza solo el tramo matcheado y conserva el resto. Aplica a todos los procesos. Los bundles actúan sobre los valores que el aspecto resuelve — no sobre logs arbitrarios que no pasan por `@ObservedProcess`.

## Capa 4: Patrones adicionales

Regex propios del consumer para formatos que no cubren los bundles.

```yaml
plataforma:
  observabilidad:
    aspecto:
      mascara:
        patrones-adicionales:
          - "\\bPOL-[0-9]{10}\\b"                  # numero de poliza interno
          - "\\bCLI-[A-Z0-9]{16}\\b"               # id cliente
```

El motor compila cada regex al arrancar. Un patrón inválido lanza `IllegalArgumentException` con contexto claro (nombre de la property y mensaje del error de compilación).

**Warning.** Los patrones se aplican a **todo** valor resuelto por el aspecto, no solo a un field específico. Un regex demasiado laxo puede enmascarar valores que no debería.

## Wrapper `ValorSensible.of(...)`

Marca opt-in por sitio para logs custom que no pasan por el aspecto.

```java
log.info("procesando rut={} tarjeta={}", ValorSensible.of(rut), ValorSensible.of(tarjeta));
```

`ValorSensible.of(valor).toString()` devuelve la constante `*****`. El log sale enmascarado sin depender de patrones ni de anotaciones en el modelo.

El reemplazo del wrapper es **fijo y no configurable** (deliberadamente: un estado global mutable configurado por bean sorprende en tests y en JVMs con varios contextos). La property `plataforma.observabilidad.aspecto.mascara.reemplazo` aplica al motor y al catálogo de cabeceras, no a este wrapper.

Útil cuando:

- El log no pasa por `@ObservedProcess` y el valor no debe llegar crudo al pipeline.
- La PII no tiene formato reconocible por los bundles (nombres, direcciones libres, IDs internos ambiguos).
- El log específico requiere marca explícita para revisión de código.

Ver `ValorSensible#valorOriginal()` para recuperar el valor crudo desde tests o herramientas de instrumentación.

**No hay guardrail global de logs en el starter.** Un `log.info("rut={}", rut)` sin `ValorSensible.of(...)` sale crudo del proceso. El enmascaramiento dentro del proceso cubre lo que pasa por el aspecto y por el catálogo de cabeceras; para el resto, la red de seguridad global es el redaction processor del Collector, responsabilidad de infra.

Un `TurboFilter` de Logback no sirve como alternativa: para las llamadas de uno y dos argumentos —la inmensa mayoría— Logback construye un array temporal para los filtros y otro nuevo con los valores originales para el evento, así que cualquier mutación se descarta silenciosamente.

## Masking en cabeceras del catálogo

Cada cabecera del catálogo tiene su propia política de masking en `mascara.*`. Los puntos de entrada (filtro HTTP y propagador de mensajería) la aplican al escribir el valor al MDC.

```yaml
plataforma:
  observabilidad:
    cabeceras:
      adicionales:
        - nombre: X-CANAL-DIGITAL
          propagar: false
          mascara:
            activa: true
            patron: "^(.).*(.)$"
            reemplazo: "$1***$2"
```

Tres modos de `MascaraCabecera`:

- **Reemplazo completo**: `activa=true`, `patron=null`. Reemplaza todo el valor por `reemplazo`.
- **Reemplazo por regex**: `activa=true`, `patron` con grupos. Sustituye según `reemplazo` con backreferences (`$1`, `$2`). Útil para dejar visibles algunos dígitos: `1234********5678`.
- **Sin masking**: `activa=false`. Devuelve el valor original.

**Invariante: máscara y propagación son incompatibles.** Una cabecera con `mascara.activa=true` no puede tener `propagar=true` — el catálogo lo valida al arrancar y lanza `IllegalArgumentException`. El valor enmascarado existe solo en el MDC y los logs locales; jamás viaja a otros servicios ni vuelve en el response. Si la cabecera debe viajar, no lleva máscara.

El catálogo también valida al arrancar que el `mascara.patron` compile y que el `reemplazo` sea aplicable (backreferences dentro del rango de grupos, `${nombre}` existente, sin `$` ni `\` colgantes).

## WARN al arrancar sin masking

El starter emite un WARN al arrancar cuando detecta al menos un `@ObservedProcess` en la aplicación y no hay ningún bundle activado ni patrones adicionales configurados:

```
[plataforma-observability] Detectado uso de @ObservedProcess sin masking configurado. Cualquier
informacion personal que resuelvan los @ObservedField pasa cruda al log.
```

Dos formas de silenciar:

1. Activar al menos un bundle o agregar un patrón adicional.
2. Anotar los DTOs con `@PII` en las properties personales y desactivar el WARN con `plataforma.observabilidad.aspecto.mascara.warn-ausente: false`.

## Configuración del reemplazo

```yaml
plataforma:
  observabilidad:
    aspecto:
      mascara:
        reemplazo: "REDACTED"     # default: *****
```

Aplica a todas las capas del aspecto (`mask = true`, `@PII`, bundles y patrones adicionales). No aplica a `ValorSensible.of(...)`, cuyo reemplazo es la constante `*****`. El `mascara.reemplazo` de cada cabecera define su propio reemplazo local.

## Ejemplo end-to-end

Configuración:

```yaml
plataforma:
  observabilidad:
    aspecto:
      mascara:
        bundles:
          rut-chileno: true
          email: true
        patrones-adicionales:
          - "\\bPOL-[0-9]{10}\\b"
        reemplazo: "*****"
```

DTO:

```java
public record CrearContratoRequest(
    String tipoProducto,
    @PII String rut,
    @PII String nombreCompleto,
    String numeroPoliza,
    String email) {}
```

Servicio:

```java
@ObservedProcess(operacion = "CREAR_CONTRATO", idEvento = "CONTRATO_CREADO", fields = {
    @ObservedField(name = "tipoProducto",    expression = "#request.tipoProducto"),
    @ObservedField(name = "rut",             expression = "#request.rut"),
    @ObservedField(name = "nombreCompleto",  expression = "#request.nombreCompleto"),
    @ObservedField(name = "numeroPoliza",    expression = "#request.numeroPoliza"),
    @ObservedField(name = "email",           expression = "#request.email"),
})
public Contrato crear(CrearContratoRequest request) { ... }
```

Input:

```java
new CrearContratoRequest(
    "VIDA",
    "12.345.678-9",
    "Juan Perez",
    "POL-1234567890",
    "juan.perez@correo.cl");
```

Log:

```
INFO observed-process-end operation=CREAR_CONTRATO method=crear durationMs=87
     tipoProducto=VIDA rut=***** nombreCompleto=***** numeroPoliza=***** email=*****
```

- `rut` → capa 2 (`@PII`) o capa 3 (bundle RUT chileno). Ambas devuelven `*****`.
- `nombreCompleto` → capa 2 (`@PII`).
- `numeroPoliza` → capa 4 (patrón adicional `POL-\d{10}`).
- `email` → capa 3 (bundle email).
- `tipoProducto` → sin match, valor original.

En este ejemplo cada valor es el dato sensible completo, así que el tramo matcheado coincide con el valor entero. Cuando el dato sensible está incrustado en un texto más largo, el reemplazo es parcial: un field `glosa` resuelto a `"Proceso 12.345.678-9 finalizado"` sale como `glosa=Proceso ***** finalizado`.

## Casos borde

### DTO Java bean con setter/getter

El detector de `@PII` busca la anotación en el field, en el getter y en el record component. Coloca la anotación en la property de forma canónica y funciona con records, POJOs y clases Lombok. Sobre parámetros directos, la anotación va en el parámetro (`void consultar(@PII String rut)`).

### Expresión SpEL compleja

`#items.?[activo].nombre` o `#request.getPersona().getRut()` no son paths simples. El detector devuelve `false` y no aplica auto-detect. Usar `mask = true` explícito.

### Teléfono fijo o número de tarjeta que no se enmascara

Comportamiento esperado de los bundles: un fijo sin prefijo `+56`/`56` y una corrida de dígitos sin prefijo de emisor no matchean, para no destruir folios, epochs e IDs internos. El respaldo para esos formatos es `@PII` en el modelo o parámetro, o `mask = true` en el field.

### Regex incorrecto

El motor rechaza el arranque con:

```
IllegalArgumentException: Regex invalido en plataforma.observabilidad.aspecto.mascara.patrones-adicionales[0]: <mensaje>
```

Corregir la config antes de reintentar.

### Un log custom sale con PII cruda

`log.info("rut={}", rut)` no pasa por el aspecto y el starter no lo intercepta. Envolver el valor con `ValorSensible.of(rut)`, o mover el log a un `@ObservedField` de un proceso observado. El redaction processor del Collector es la última línea de defensa antes del backend.

### El campo pasa pero el log muestra `*****` cuando no debería

Un bundle o patrón adicional demasiado laxo. Revisar los patrones activos y probar el valor contra cada uno de forma aislada. Todos los patterns activos se aplican en secuencia: cualquiera que matchee reemplaza su tramo.

## Enlaces

- [`@ObservedProcess` y `@ObservedField`](observed-process.md)
- [Cabeceras HTTP y catálogo](cabeceras-http.md)
- [Propagación de salida](propagacion-salida.md)
