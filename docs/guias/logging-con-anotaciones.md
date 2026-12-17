[← Documentación](../README.md)

# Logging con anotaciones

`@ObservedProcess` reemplaza el patrón manual de instrumentar un caso de uso — log de entrada, medir tiempo, log de salida, `catch`, log de error — por una anotación que emite lo mismo de forma idéntica en todos los servicios del ecosistema.

Esta guía cubre todo el logging declarativo: los tres eventos que produce, cómo controlarlos, cómo adjuntar datos de negocio, cómo redactar el mensaje y cómo evitar que un dato personal salga en texto plano.

Si vienes de cero, empieza por [De cero a observabilidad](de-cero-a-observabilidad.md).

---

## El modelo

Una anotación sobre un método de un bean Spring produce, por invocación, hasta tres registros:

```java
@Service
public class EnviarNotificacion {

  @ObservedProcess(operation = "ENVIAR_NOTIFICACION", eventId = "NOTIFICACION_ENVIADA")
  public Resultado ejecutar(String destinatario) {
    return repositorio.guardar(destinatario);
  }
}
```

```
09:14:22.118 INFO  [CORR-3f2a...] c.e.s.EnviarNotificacion - observed-process-start operation="ENVIAR_NOTIFICACION" method="ejecutar"
09:14:22.205 INFO  [CORR-3f2a...] c.e.s.EnviarNotificacion - observed-process-end operation="ENVIAR_NOTIFICACION" method="ejecutar" durationMs=87
```

Dos detalles que importan al leer ese output:

**El logger es el de la clase de negocio**, no el del starter. `c.a.s.EnviarNotificacion` significa que las reglas de nivel por paquete del consumer se aplican tal cual, y que activar DEBUG sobre un paquete propio afecta también a lo que emite el aspecto sobre ese paquete.

**Los campos son `keyValuePairs` estructurados**, no texto concatenado. En consola los imprime el `%kvp` del patrón; en OTLP viajan como atributos indexados del registro. Ninguna consulta del backend tiene que parsear el mensaje.

### Activación

Con el starter en el classpath el aspecto ya está registrado. No hay que configurar nada, solo anotar. Opt-out global: `plataforma.observability.aspect.enabled: false`.

---

## Los tres eventos

| Evento | Cuándo | Nivel | Se apaga con |
|---|---|---|---|
| `observed-process-start` | antes de ejecutar el método | INFO | `logStart = OFF`, o global `plataforma.observability.aspect.log-start-enabled: false` |
| `observed-process-end` | el método retornó | INFO, o WARN si superó `warnOverMs` | `logEnd = OFF` |
| `observed-process-error` | el método lanzó | ERROR | `logError = OFF` |

`end` y `error` son excluyentes: por invocación sale uno de los dos, nunca ambos.

### Qué campos lleva cada uno

En este orden, seguidos por los `@ObservedField` declarados:

| Campo | start | end | error | Contenido |
|---|:---:|:---:|:---:|---|
| `operation` | ● | ● | ● | El valor de `operation`, tal como se declaró |
| `method` | ● | ● | ● | Nombre del método interceptado |
| `durationMs` | | ● | ● | Duración medida por el aspecto |
| `thresholdMs` | | ○ | | Solo cuando se superó `warnOverMs` |
| `error.type` | | | ● | Nombre simple de la clase de la excepción |
| `errorOriginClass` | | | ● | Primer frame del stack que no es JDK, Spring, AspectJ ni starter |
| `errorOriginMethod` | | | ● | |
| `errorOriginLine` | | | ● | |

El evento de error además lleva la excepción completa como causa, así que el stack trace viaja íntegro.

`error.type` usa el nombre simple y no el completo por cardinalidad: también es tag de la métrica, donde el paquete no aporta y sí multiplica series. El paquete se recupera del stack.

### El origen del error

Los tres campos `errorOrigin*` son la razón principal para no escribir el `catch` a mano. El aspecto camina el stack y devuelve el primer frame que no pertenece a `java.`, `jdk.`, `sun.`, `org.springframework.`, `org.aspectj.` ni al propio starter:

```
observed-process-error operation="RECIBIR_COTIZACION" method="ejecutar" durationMs=183
  error.type="ProcesoRechazadoException"
  errorOriginClass="com.ejemplo.srv.RecibirCotizacion"
  errorOriginMethod="registrar"
  errorOriginLine=64
```

Sin eso, el primer frame visible sería el proxy CGLIB de Spring, que no dice nada. Con eso, el log apunta a la línea 64 del código propio antes de que nadie abra el stack trace.

---

## Atributos de `@ObservedProcess`

| Atributo | Tipo | Default | Rol |
|---|---|---|---|
| `operation` | `String` | obligatorio | Nombre estable de la operación. Tag `operation` en métricas y span, campo en cada log. Constante del dominio, nunca un valor calculado. |
| `eventId` | `String` | `""` | Evento de negocio en `UPPER_SNAKE_CASE`. Va al MDC bajo `X-ID-EVENTO`. Si el contexto ya trae uno, el recibido gana. Si se omite, se usa `operation`. |
| `fields` | `ObservedField[]` | `{}` | Campos de negocio resueltos con SpEL sobre los argumentos. |
| `logStart` | `LogToggle` | `DEFAULT` | Control del evento de inicio. |
| `logEnd` | `LogToggle` | `DEFAULT` | Control del evento de fin. |
| `logError` | `LogToggle` | `DEFAULT` | Control del evento de error. |
| `warnOverMs` | `long` | `-1` | Umbral de lentitud en milisegundos. |
| `startMessage` | `String` | `""` | Texto de negocio para el evento de inicio. |
| `endMessage` | `String` | `""` | Texto de negocio para el evento de fin. |
| `errorMessage` | `String` | `""` | Texto de negocio para el evento de error. |
| `startMessageKey` | `String` | `""` | Clave de `messages.properties` para el evento de inicio. Excluyente con `startMessage`. |
| `endMessageKey` | `String` | `""` | Clave de `messages.properties` para el evento de fin. Excluyente con `endMessage`. |
| `errorMessageKey` | `String` | `""` | Clave de `messages.properties` para el evento de error. Excluyente con `errorMessage`. |
| `messageMode` | `MessageMode` | `APPEND` | Si los textos se agregan al literal del evento o lo reemplazan. |

### `LogToggle`: por qué es tri-estado

Un booleano solo puede apagar. `LogToggle` tiene tres valores para que el override local pueda también **encender** un evento que está apagado globalmente:

| Valor | Global encendido | Global apagado |
|---|---|---|
| `DEFAULT` | emite | no emite |
| `ON` | emite | **emite** |
| `OFF` | no emite | no emite |

Solo `logStart` tiene apagado global (`plataforma.observability.aspect.log-start-enabled`). Para `end` y `error`, `DEFAULT` equivale a encendido siempre: el fin de la operación es la evidencia principal y no hay una razón sistémica para apagarlo en todo un servicio.

El caso típico: bajar el volumen de una operación que corre miles de veces por minuto, sin perder el registro del resto.

```java
@ObservedProcess(operation = "CONSULTAR_SALDO", logStart = LogToggle.OFF)
public Saldo consultar(String cuentaId) { ... }
```

Y el inverso: un servicio apaga el start globalmente, pero una operación crítica lo conserva.

```java
@ObservedProcess(operation = "CERRAR_PERIODO", logStart = LogToggle.ON)
public Cierre cerrar() { ... }
```

### `warnOverMs`: latencia sospechosa sin un `if`

Cuando la duración supera el umbral, el evento de fin sube de INFO a WARN y agrega `thresholdMs`:

```java
@ObservedProcess(operation = "CONSULTAR_SALDO", warnOverMs = 500)
public Saldo consultar(String cuentaId) { ... }
```

```
WARN observed-process-end operation="CONSULTAR_SALDO" method="consultar" durationMs=812 thresholdMs=500
```

Reglas exactas:

- La comparación es **estrictamente mayor**: con `warnOverMs = 500`, exactamente 500 ms sigue en INFO.
- `-1` (el default) nunca promueve.
- `0` promueve cualquier duración mayor que cero, que en la práctica es todo.
- **Solo aplica al evento de fin.** El error siempre es ERROR y nunca lleva `thresholdMs`.

El valor es un contrato de latencia declarado en el código, junto a la operación que lo tiene. Una alerta sobre "WARN de este servicio" atrapa las degradaciones sin que nadie escriba una regla por operación en el backend.

---

## Mensajes de negocio

El texto de los tres eventos se puede enriquecer con `startMessage`, `endMessage` y `errorMessage`. Admiten **placeholders `{nombre}`** que se reemplazan por el valor del campo homónimo de ese evento.

```java
@ObservedProcess(
    operation = "RECIBIR_COTIZACION",
    startMessage = "Recibiendo cotizacion {folio} por {canal}",
    endMessage   = "Cotizacion {folio} {estado} en {durationMs} ms",
    errorMessage = "La cotizacion {folio} fallo en {errorOriginMethod}",
    fields = {
      @ObservedField(name = "folio",  expression = "#solicitud.folio"),
      @ObservedField(name = "canal",  expression = "#solicitud.canal"),
      @ObservedField(name = "estado", expression = "#result.estado")
    })
public CotizacionAceptada ejecutar(CotizacionRequest solicitud) { ... }
```

```
INFO  observed-process-start: Recibiendo cotizacion 88213 por WEB operation="RECIBIR_COTIZACION" method="ejecutar" folio="88213" canal="WEB"
INFO  observed-process-end: Cotizacion 88213 ACEPTADA en 142 ms operation="RECIBIR_COTIZACION" method="ejecutar" durationMs=142 folio="88213" canal="WEB" estado="ACEPTADA"
```

### Qué puede referenciar cada mensaje

| Mensaje | Campos disponibles |
|---|---|
| `startMessage` | `operation`, `method`, y los `@ObservedField` sobre los argumentos |
| `endMessage` | los anteriores, más `durationMs`, `thresholdMs` y los `@ObservedField` sobre `#result` |
| `errorMessage` | los de entrada, más `durationMs`, `error.type`, `errorOriginClass`, `errorOriginMethod`, `errorOriginLine` |

Un placeholder que no corresponde a ningún campo de ese evento es un **error de configuración** y se detecta al construir el plan del método:

```
El placeholder {inexistente} de @ObservedProcess.endMessage en ejecutar no corresponde
a ningun campo de ese evento. Disponibles: canal, durationMs, estado, folio, method,
operation, thresholdMs.
```

Un campo que sí existe pero no resolvió valor en esa invocación rinde `-`. Es el caso de `{thresholdMs}` cuando la operación no fue lenta.

Las llaves que no forman un placeholder válido quedan como texto literal, así que un mensaje con JSON o con `{}` no rompe nada.

### El texto desde `messages.properties`

Los tres mensajes tienen un atributo hermano que toma el texto de un bundle en vez del código: `startMessageKey`, `endMessageKey` y `errorMessageKey`.

```java
@ObservedProcess(
    operation = "RECIBIR_COTIZACION",
    endMessageKey   = "cotizacion.aceptada",
    errorMessageKey = "cotizacion.rechazada",
    fields = @ObservedField(name = "folio", expression = "#solicitud.folio"))
public CotizacionAceptada ejecutar(CotizacionRequest solicitud) { ... }
```

```properties
# messages.properties
cotizacion.aceptada=Cotizacion {folio} aceptada en {durationMs} ms
cotizacion.rechazada=La cotizacion {folio} fue rechazada
```

```
INFO  observed-process-end: Cotizacion 88213 aceptada en 142 ms operation="RECIBIR_COTIZACION" durationMs=142 folio="88213"
```

Sirve para centralizar la redacción de los mensajes de un servicio en un archivo, y para poder ajustarla sin recompilar.

**Los placeholders funcionan igual que en un literal.** El texto que sale del bundle pasa por el mismo renderizador, así que puede referenciar tanto los `@ObservedField` declarados como los campos del propio aspecto:

```java
@ObservedProcess(
    operation = "CONSULTAR_CLIENTE",
    endMessageKey   = "cliente.consultado",
    errorMessageKey = "cliente.no.encontrado",
    fields = {
      @ObservedField(name = "rut",    expression = "#solicitud.rut"),
      @ObservedField(name = "canal",  expression = "#solicitud.canal"),
      @ObservedField(name = "estado", expression = "#result.estado")
    })
public Cliente consultar(@PII ConsultaRequest solicitud) { ... }
```

```properties
# messages.properties
cliente.consultado=El proceso funciono para el rut {rut} por {canal}, termino {estado} en {durationMs} ms
cliente.no.encontrado=No se encontro el cliente {rut}: fallo {error.type} en {errorOriginMethod}
```

```
INFO  observed-process-end: El proceso funciono para el rut ***** por WEB, termino ENCONTRADO en 142 ms operation="CONSULTAR_CLIENTE" method="consultar" durationMs=142 rut="*****" canal="WEB" estado="ENCONTRADO"

ERROR observed-process-error: No se encontro el cliente *****: fallo ClienteNoExisteException en buscar operation="CONSULTAR_CLIENTE" durationMs=88 error.type="ClienteNoExisteException" errorOriginMethod="buscar" rut="*****"
```

Tres cosas de ese ejemplo:

- **El placeholder nombra el campo, no la expresión.** Es `{rut}` — el `name` del `@ObservedField` —, nunca `{#solicitud.rut}` ni `@rut`. Hay que declarar el campo antes de poder referenciarlo.
- **`{rut}` sale enmascarado**, porque el valor que llega al texto ya pasó por `@PII` y por el motor de masking. Esa es la razón de que el mensaje no evalúe SpEL por su cuenta.
- **Los campos del aspecto también se pueden usar**: `{durationMs}`, `{operation}`, `{method}`, y en el evento de error `{error.type}`, `{errorOriginClass}`, `{errorOriginMethod}` y `{errorOriginLine}`.

Las reglas:

- **Excluyentes por evento.** Declarar `endMessage` y `endMessageKey` a la vez es un error de configuración — no habría forma de saber cuál gana. Se detecta al construir el plan del método.
- **Los placeholders funcionan igual**, y también `messageMode`.
- **Una clave ausente del bundle se emite a sí misma**, con un WARN una vez. Un archivo de mensajes mal editado degrada la legibilidad del log; no tumba la operación de negocio.
- **Los placeholders del bundle no se validan al construir el plan.** El texto vive fuera del código y puede cambiar sin recompilar, así que un `{campo}` desconocido en el bundle rinde `-` al emitir, en vez de romper. Con texto literal la validación sí es temprana.
- **No actives `spring.messages.always-use-message-format`.** Con esa property en `true`, Spring pasa el texto del bundle por `MessageFormat`, que exige un índice numérico entre llaves (`{0}`) y no tolera un nombre. El starter lo absorbe — el evento se emite con la clave como texto y un WARN, con todos sus campos intactos — pero pierdes la redacción del mensaje. El default de Boot es `false` y conviene dejarlo así.

Sobre el idioma: la resolución usa un **locale fijo**, el bundle base (`messages.properties`) salvo que se configure otro con `plataforma.observability.aspect.message-locale`. Nunca el locale del request. Los logs son para operadores, no para el usuario final: si dos requests con `Accept-Language` distinto produjeran textos distintos para el mismo evento, el agrupamiento en el backend se rompería y un runbook dejaría de servir.

### Por qué placeholders y no SpEL

El valor que llega al texto es **el que ya resolvió el aspecto**: pasó por la política de nombres, por el motor de masking y por la detección de `@PII`. Evaluar una expresión dentro del mensaje sería una segunda ruta sin esas garantías — una vía de escape para que un dato personal salga en texto plano justo en el lugar más visible del registro.

Además el valor sigue estando también como campo estructurado, así que el mensaje se puede leer y el dato se puede consultar, sin duplicar el trabajo de resolverlo.

### `APPEND` y `REPLACE`

Por default el texto se **agrega** al literal del evento, separado por `": "`. Con `messageMode = MessageMode.REPLACE` lo reemplaza:

```java
@ObservedProcess(
    operation = "RECIBIR_COTIZACION",
    endMessage = "Cotizacion aceptada",
    messageMode = MessageMode.REPLACE)
```

```
INFO  Cotizacion aceptada operation="RECIBIR_COTIZACION" method="ejecutar" durationMs=142
```

El default es `APPEND` por una razón concreta: `observed-process-end` es el mismo literal en todos los servicios del ecosistema, así que una sola consulta en el backend recupera los fines de proceso de cualquier aplicación — y los runbooks se escriben una vez. Un servicio que reemplaza el texto sale de esa consulta. Sus campos siguen ahí (`operation`, `durationMs`, `outcome`), de modo que la consulta por operación nunca se pierde; lo que se pierde es la transversal.

Se recomienda `APPEND` salvo que haya un motivo explícito.

---

## `@ObservedField`

Adjunta un dato de negocio al evento. El aspecto lo resuelve con SpEL sobre los argumentos del método, usando los nombres de los parámetros como variables.

| Atributo | Tipo | Default | Rol |
|---|---|---|---|
| `name` | `String` | obligatorio | Clave del `keyValuePair`. También clave del MDC si el scope es `CONTEXT`. |
| `expression` | `String` | obligatorio | SpEL sobre los parámetros (`#solicitud.folio`). Acepta `#result` para el valor de retorno. |
| `required` | `boolean` | `false` | Con `true`, lanza `IllegalStateException` si no resuelve un valor válido. |
| `scope` | `ObservedFieldScope` | `EVENT` | Destino **adicional** al log. |
| `mask` | `boolean` | `false` | Con `true`, reemplaza el valor completo sin evaluar patrones. |

### Los scopes no son niveles anidados

Esta es la parte que más confunde, así que va explícita: **el log es la base común de los tres scopes**. Un campo declarado siempre aparece como `keyValuePair` del evento, sea cual sea su scope. Lo que el scope elige es **un** destino adicional.

| Scope | `keyValuePair` del log | MDC | Tag de la métrica | Atributo del span |
|---|:---:|:---:|:---:|:---:|
| `EVENT` (default) | ● | | | |
| `CONTEXT` | ● | ● | | |
| `METRIC` | ● | | ● | ● |

`METRIC` **no incluye** `CONTEXT`, y `CONTEXT` **no incluye** `METRIC`. No hay jerarquía: son destinos paralelos que comparten el log como piso.

Consecuencia práctica: para tener un mismo dato en el MDC **y** como tag de la métrica hay que declararlo dos veces, con nombres distintos.

```java
fields = {
  @ObservedField(name = "loteActual",   expression = "#lote", scope = ObservedFieldScope.CONTEXT),
  @ObservedField(name = "tipoDeLote",   expression = "#lote.tipo", scope = ObservedFieldScope.METRIC)
}
```

El recorrido de un valor, en orden:

```
expresión SpEL sobre los argumentos
        ↓
FieldPolicy: valida el nombre, normaliza el valor
        ↓
masking: @PII / mask=true / presets
        ↓
validación: no vacío, ≤256 caracteres, sin saltos de línea
        ↓
   ┌────┴──────────────┬──────────────────┐
   ↓                   ↓                  ↓
log del evento     MDC (CONTEXT)   métrica y span (METRIC)
 (siempre)
```

### Cuándo usar cada scope

**`EVENT`** — el default y lo correcto en la mayoría de los casos. El dato describe *este* evento y no hace falta en ningún otro lado: un folio, un identificador, un nombre de archivo.

**`CONTEXT`** — el dato describe *todo lo que pasa dentro del método*, incluidos los logs de las clases que llama. Un número de lote en un proceso batch, por ejemplo. Contamina el resto del log, así que se usa con criterio: si el valor es específico del evento y no del contexto, corresponde `EVENT`.

```java
@ObservedProcess(
    operation = "PROCESAR_LOTE",
    fields = @ObservedField(name = "loteActual", expression = "#lote",
                            scope = ObservedFieldScope.CONTEXT))
public void procesar(String lote) { ... }
```

```
observed-process-start operation="PROCESAR_LOTE" method="procesar" loteActual="lote-9"
                       ↑ y además, durante toda la ejecución, MDC[loteActual]=lote-9
```

Cualquier `log.debug(...)` de una clase llamada dentro de ese método sale con `loteActual` puesto, sin recibirlo por parámetro.

**`METRIC`** — el dato es una **dimensión de análisis**, no un identificador. Institución, tipo de proceso, estado final. Detalle en [Métricas con anotaciones](metricas-con-anotaciones.md#dimensiones-sin-escribir-codigo).

> **El valor debe ser de baja cardinalidad.** Cada valor distinto crea una serie temporal nueva. El guardrail del starter atrapa el error cuando el *nombre* del tag delata un identificador, pero un nombre inocente con valores explosivos (`"tipo", folioDelArchivo`) pasa igual. El diseño es responsabilidad de quien anota.

### Campos sobre el resultado

Una expresión que usa `#result` se resuelve **después** de ejecutar el método y aparece **solo en el evento de fin**:

```java
@ObservedProcess(operation = "CREAR_PROCESO", fields = {
    @ObservedField(name = "id",     expression = "#solicitud.id", required = true),
    @ObservedField(name = "estado", expression = "#result.estado")
})
public Resultado crear(CrearRequest solicitud) { ... }
```

```
INFO observed-process-start operation="CREAR_PROCESO" method="crear" id="PRC-42"
INFO observed-process-end   operation="CREAR_PROCESO" method="crear" durationMs=87 id="PRC-42" estado="FINALIZADO"
```

Tres restricciones:

- **No admite `scope = CONTEXT`.** El MDC se abre antes de ejecutar el método; un valor del resultado llegaría tarde. La combinación falla al construir el plan.
- **No dispara la detección de `@PII`.** No hay parámetro que inspeccionar. Para un campo sensible sobre el resultado hay que usar `mask = true` explícito.
- **Sí admite `scope = METRIC`.** El tag se agrega antes de cerrar la observación, así que el timer lo registra. Es la forma correcta de etiquetar por estado final.

### Reglas de validez

Un valor se descarta silenciosamente si es nulo, está en blanco, supera 256 caracteres o contiene un salto de línea — esto último para que un valor externo no pueda inyectar una línea falsa en el log. Con `required = true`, en vez de descartarse lanza `IllegalStateException`.

El nombre debe cumplir `[A-Za-z][A-Za-z0-9._-]{0,127}` y no puede ser:

- Uno de los **13 nombres que la política default rechaza**: `authorization`, `cookie`, `set-cookie`, `password`, `contrasena`, `contraseña`, `secret`, `token`, `access-token`, `refresh-token`, `api-key`, `payload`, `body`. Son las claves cuyo contenido, casi por definición, no debe estar en un log.
- Una **cabecera del catálogo** (`X-CORRELACION-ID`, `X-ID-EVENTO`, las adicionales del consumer). Esas las administra el filtro HTTP o la propia anotación via `eventId`.
- Un **campo que el aspecto ya emite**: `operation`, `method`, `durationMs`, `thresholdMs`, `error.type`, `errorOriginClass`, `errorOriginMethod`, `errorOriginLine`. Redefinirlos dejaría la clave repetida en el registro y haría ambiguo un `{operation}` en un mensaje.

Para reemplazar la política default, exponer un bean propio de `FieldPolicy`.

---

## Datos personales

Cuatro capas, de la más amplia a la más puntual.

### 1. Presets por expresión regular

Reemplazan **solo el tramo que coincide**, en cualquier valor que pase por el aspecto:

```yaml
plataforma:
  observability:
    aspect:
      masking:
        presets:
          rut: true
          chilean-phone: true
          email: true
          credit-card: true
        extra-patterns:
          - "\\bPOL-\\d{8}\\b"
```

```
"Proceso 12.345.678-9 finalizado"  →  "Proceso ***** finalizado"
```

Vienen apagados: no todos los servicios manejan datos personales y cada preset activo es una expresión regular por valor. El criterio de diseño de los patrones es **precisión sobre cobertura** — un teléfono fijo sin prefijo `+56` no coincide a propósito, porque colisionaría con folios y números de operación. El falso negativo tiene respaldo en las otras tres capas.

### 2. `@PII` en el modelo

Marca la property y el aspecto la enmascara sin configurar ningún preset:

```java
public record CotizacionRequest(String canal, @PII String rut, String folio) {}
```

Funciona sobre record components, fields y getters, y hereda por la jerarquía de clases. La detección es por **duck typing**: cualquier anotación cuyo nombre simple sea `PII` sirve, venga del paquete que venga. Un servicio que ya tiene su propia `@PII` no necesita cambiar de anotación.

### 3. `@PII` en el parámetro del método

Cuando el DTO viene de otro módulo, está generado, o simplemente es más claro marcarlo en el punto de uso:

```java
@ObservedProcess(
    operation = "CONSULTAR_CLIENTE",
    fields = @ObservedField(name = "rut", expression = "#rut"))
public Cliente consultar(@PII String rut) { ... }
```

Un parámetro anotado **contamina todo lo que sale de él**, no solo la variable directa:

```java
@ObservedProcess(
    operation = "RECIBIR_COTIZACION",
    fields = {
      @ObservedField(name = "rut",       expression = "#solicitud.rut"),
      @ObservedField(name = "direccion", expression = "#solicitud.datos.direccion")
    })
public CotizacionAceptada ejecutar(@PII CotizacionRequest solicitud) { ... }
```

Los dos campos salen enmascarados aunque `CotizacionRequest` no tenga ninguna anotación. Es la forma de marcar un DTO entero como sensible sin tocarlo.

Dos límites que conviene tener presentes:

- La detección cubre **paths simples**: la variable sola (`#rut`) o un encadenamiento de accesos a property (`#solicitud.datos.direccion`). Una llamada a método (`#solicitud.rut.toUpperCase()`), un indexador o una selección (`#items.?[activo].nombre`) no se detectan. Ahí corresponde `mask = true`.
- `@PII` actúa sobre lo que resuelve el aspecto. Un `log.info("rut {}", rut)` escrito a mano en el cuerpo del método no pasa por ahí — para eso está la capa 4.

### 4. `mask = true` y `SensitiveValue`

`mask = true` reemplaza el valor **completo** sin evaluar ningún patrón. Es el fallback para lo que las capas anteriores no alcanzan:

```java
@ObservedField(name = "datosCliente", expression = "#result.resumen", mask = true)
```

Y para un log propio, fuera de la anotación:

```java
log.info("Consultando cliente rut={}", SensitiveValue.of(rut));
```

`SensitiveValue` reemplaza en su `toString()`, así que el valor original nunca se formatea. El reemplazo es constante y deliberadamente no configurable: es una barrera, no un formato.

Detalle completo en [Masking de PII](../funcionalidades/masking-pii.md).

---

## Contexto fuera de HTTP

El aspecto **lee** la correlación del contexto vigente, nunca la acuña. Quien la acuña es el punto de entrada. Para un proceso que no entra por HTTP ni por mensajería — un `@Scheduled`, un `CommandLineRunner`, un trigger de Cloud Scheduler o de Eventarc — el punto de entrada se abre a mano:

```java
@Component
public class ConciliacionDiaria {

  private final Observability observability;

  @Scheduled(cron = "0 0 3 * * *")
  public void ejecutar() {
    try (ObservabilityScope scope = observability.openNew("CONCILIACION_DIARIA")) {
      conciliar();   // aquí adentro, @ObservedProcess ya tiene correlación
    }
  }
}
```

`openNew` acuña una correlación nueva. `continueFrom(recibida, eventId)` continúa una que llegó por otro canal, y si el valor recibido no es válido lo descarta y acuña uno nuevo: la capa de observabilidad no rechaza trabajo por un valor de telemetría mal formado.

Si ningún punto de entrada abrió contexto, la correlación **no aparece** en los logs. Los corchetes vacíos son la señal visible de que falta abrirlo.

Cada alcance restaura **solo las claves que él escribió**, recuperando el valor previo o removiendo la clave si no había. No toca `traceId` ni `spanId`, ni las claves de otros componentes.

---

## Cuándo la anotación no dispara

`@ObservedProcess` depende de que Spring AOP pueda interceptar el método. Cuatro casos en que no puede:

| Situación | Por qué | Salida |
|---|---|---|
| El método es `private` | Spring AOP solo intercepta métodos públicos | Extraer a un colaborador público |
| El método es `static` | No hay instancia que proxyar | Extraer a un método de instancia |
| El método es `final` | CGLIB no puede sobreescribirlo | Quitar el `final` |
| Self-invocation (`this.metodo()`) | La llamada no pasa por el proxy | Extraer a otro bean, o inyectar el propio bean |
| La clase no es un bean Spring | No hay proxy | Instrumentar a mano con `ObservabilityContext.open(...)` |

Los primeros tres los detecta el starter al arrancar y avisa:

```
@ObservedProcess en com.ejemplo.srv.Facade#privado no sera interceptado por Spring AOP: el metodo
es private. La anotacion es un no-op silencioso — extrae el metodo a un colaborador publico o
elimina la anotacion. (Control: plataforma.observability.aspect.validate-interceptable)
```

Modos: `warn` (default), `fail` (aborta el arranque) y `off`.

La self-invocation **no es detectable estáticamente** y por eso no aparece en esa validación. Es el caso que más silenciosamente rompe la instrumentación.

---

## Errores de configuración: cuándo aparecen

Todo lo derivable de la anotación — parseo de las expresiones, validación de nombres, choque con el catálogo, detección de `@PII`, detección de `#result`, validación de los placeholders de los mensajes — se calcula **una vez por método** y se cachea. Por invocación solo se evalúan las expresiones y se validan los valores.

La consecuencia práctica: un error de declaración aparece en la **primera invocación** del método, no al arrancar la aplicación. Un `@ObservedProcess` mal escrito en un endpoint poco usado puede pasar el despliegue y fallar días después. Conviene que los tests de integración ejerzan al menos una vez cada método anotado.

Errores que se lanzan así:

| Mensaje | Causa |
|---|---|
| `@ObservedProcess.operacion no puede estar vacio` | `operation` en blanco |
| `@ObservedProcess.idEvento no cumple el patron del catalogo` | `eventId` u `operation` fuera de `UPPER_SNAKE_CASE` |
| `Nombre de campo invalido` | `name` no cumple el patrón de nombres |
| `El campo X no está permitido en observabilidad` | Nombre en la lista de la política default |
| `El campo X pertenece al catalogo de cabeceras` | Nombre de una cabecera del catálogo |
| `El campo X usa un nombre que el aspecto ya emite` | Nombre reservado (`durationMs`, `operation`, …) |
| `El campo X usa #result con scope=CONTEXT` | Combinación imposible |
| `El placeholder {X} … no corresponde a ningun campo` | Placeholder de un literal sin campo detrás |
| `declara endMessage y endMessageKey a la vez` | Texto literal y clave de bundle para el mismo evento |
| `No fue posible resolver X` | Campo `required` que no resolvió valor |

---

## Los dos avisos de arranque

**Sin `ObservationRegistry` en el contexto:**

```
[plataforma-observability] No hay ObservationRegistry en el contexto. El aspecto @ObservedProcess
emite logs pero NO produce metricas ni spans OpenTelemetry. El starter trae
spring-boot-starter-actuator, que lo aporta: revisa si el build lo excluye, o expon un
ObservationRegistry propio.
```

Casi siempre significa que el build excluyó Actuator. Los logs siguen funcionando; las métricas y los spans no.

**Con `@ObservedProcess` y sin masking configurado:**

```
[plataforma-observability] Detectado uso de @ObservedProcess sin masking configurado. Cualquier
informacion personal que resuelvan los @ObservedField pasa cruda al log. Activa
plataforma.observability.aspect.masking.presets.* o anota tus DTOs con @PII.
```

Se silencia con `plataforma.observability.aspect.masking.warn-when-missing: false`, en un servicio que conscientemente no maneja datos personales.

---

## Interacción con el MDC

El aspecto abre el MDC **antes** de crear la observación, de modo que el evento de inicio ya vea la correlación y el evento puestos. Al terminar, el `try-with-resources` restaura el estado previo — y los eventos de fin y de error se emiten todavía con el MDC abierto.

Detalle de propagación entre hilos en [MDC y correlación](../conceptos/mdc-y-correlacion.md) y [Virtual Threads](../conceptos/virtual-threads.md).

---

## Enlaces

- [Métricas con anotaciones](metricas-con-anotaciones.md) — la otra mitad de lo que produce la misma anotación.
- [Trazas con anotaciones](trazas-con-anotaciones.md) — el span y su propagación.
- [Masking de PII](../funcionalidades/masking-pii.md) — las cuatro capas en detalle.
- [Niveles de log](../operacion/niveles-de-log.md) — cuándo usar INFO, WARN, ERROR y DEBUG.
- [Micrometer Observation](../conceptos/micrometer-observation.md) — el modelo detrás del aspecto y cómo agregar handlers propios.
- [Properties](../configuracion/properties.md) — referencia de `plataforma.observability.aspect.*`.
