[← Documentación](../README.md)

# `@ObservedProcess` y `@ObservedField`

Este documento cubre la anotación principal del starter para instrumentar métodos de negocio. Explica cómo se activa, qué produce, casos borde comunes y cómo se integra con el resto de la observabilidad.

## Qué es

`@ObservedProcess` marca un método de un bean Spring como proceso observable. El aspecto `AspectoProcesoObservado` envuelve la ejecución y produce tres cosas por invocación:

1. Logs estructurados: `observed-process-start`, `observed-process-end`, `observed-process-error`.
2. Una `Observation` de Micrometer con nombre `plataforma.observed.process` y tags `operation` y `outcome`. Los handlers registrados producen métrica de duración y span OpenTelemetry.
3. Escritura de `X-ID-EVENTO` al MDC durante la ejecución (desde `idEvento`). El aspecto solo lee la correlación del MDC, nunca la autogenera: eso lo hacen los puntos de entrada (filtro HTTP y propagador de mensajería). Si ningún punto de entrada abrió contexto, la correlación no aparece en los logs — señal visible de que falta abrir el contexto.

`@ObservedField` adjunta datos de negocio al evento. El aspecto resuelve el campo con SpEL sobre los argumentos del método.

## Para qué sirve

- Reemplaza el patrón manual de `log.info("start")` + `try` + `log.info("end", System.currentTimeMillis() - t0)` + `catch` + `log.error(...)`.
- Estandariza el nombre de la operación como tag de métricas y span.
- Deja rastro del `X-ID-EVENTO` en cada línea de log del método.
- Detecta el origen real de una excepción (primer frame de aplicación en el stack).
- Aplica masking automático a campos anotados con `@PII`.

## Cómo se activa

Con el starter en el classpath, el aspecto queda registrado por `AspectoObservabilidadAutoConfiguration`. No requiere configuración adicional. Solo anotar el método.

Opt-out global: `plataforma.observabilidad.aspecto.habilitado: false`.

Control del log de inicio: la property global `plataforma.observabilidad.aspecto.log-start-habilitado` (default `true`) define el comportamiento base, y cada anotación puede sobrescribirla en ambas direcciones con `logStart = ToggleLog.OFF` o `logStart = ToggleLog.ON`. Ver la tabla de atributos más abajo.

## Ejemplo mínimo

```java
@Service
public class EnviarNotificacion {

  @ObservedProcess(operacion = "ENVIAR_NOTIFICACION", idEvento = "NOTIFICACION_ENVIADA")
  public Resultado ejecutar(String destinatario) {
    return repositorio.guardar(destinatario);
  }
}
```

Log de una ejecución exitosa:

```
INFO  observed-process-start operation=ENVIAR_NOTIFICACION method=ejecutar
INFO  observed-process-end   operation=ENVIAR_NOTIFICACION method=ejecutar durationMs=87
```

## Ejemplo end-to-end con `@ObservedField` y `@PII`

DTO del request:

```java
public record EnviarNotificacionRequest(
    String canal,
    @PII String destinatario,
    @PII String telefono,
    String asunto) {}
```

Servicio:

```java
@Service
public class EnviarNotificacion {

  @ObservedProcess(
      operacion = "ENVIAR_NOTIFICACION",
      idEvento = "NOTIFICACION_ENVIADA",
      fields = {
        @ObservedField(name = "canal",        expression = "#request.canal", required = true),
        @ObservedField(name = "destinatario", expression = "#request.destinatario"),
        @ObservedField(name = "telefono",     expression = "#request.telefono"),
        @ObservedField(name = "asunto",       expression = "#request.asunto")
      })
  public Resultado ejecutar(EnviarNotificacionRequest request) {
    return delegado.enviar(request);
  }
}
```

Log resultante (con bundle `email` inactivo y `@PII` presente):

```
INFO observed-process-end operation=ENVIAR_NOTIFICACION method=ejecutar
     durationMs=142 canal=EMAIL destinatario=***** telefono=***** asunto=Bienvenido
```

`destinatario` y `telefono` viajan enmascarados porque el aspecto detectó la anotación `@PII` en el DTO. `canal` y `asunto` pasan sin cambios.

## Atributos de `@ObservedProcess`

| Atributo | Tipo | Default | Rol |
|---|---|---|---|
| `operacion` | `String` | — (obligatorio) | Nombre estable de la operación. Aparece como tag `operation` en métricas y span. Constante del dominio, no valor dinámico. |
| `idEvento` | `String` | `""` | Nombre del evento de negocio. Formato `UPPER_SNAKE_CASE`. Va al MDC bajo la clave `X-ID-EVENTO`. Si el request ya trae `X-ID-EVENTO`, el aspecto lo respeta y no lo sobrescribe. |
| `fields` | `ObservedField[]` | `{}` | Lista de campos SpEL a resolver. |
| `logStart` | `ToggleLog` | `DEFAULT` | Control de `observed-process-start`. `DEFAULT` hereda la property global `log-start-habilitado`; `ON` y `OFF` la sobrescriben en ambas direcciones (el local puede apagar y también encender un start apagado globalmente). |
| `logEnd` | `ToggleLog` | `DEFAULT` | Control de `observed-process-end`. `DEFAULT` equivale a encendido — el fin de la operación es la evidencia principal y no tiene apagado global. Solo un `OFF` explícito por operación lo silencia. |
| `logError` | `ToggleLog` | `DEFAULT` | Control de `observed-process-error`. `DEFAULT` equivale a encendido. Apagarlo no suprime la excepción ni el tag `outcome=ERROR` de la métrica, solo el log del aspecto. |
| `warnSobreMs` | `long` | `-1` | Umbral de lentitud en milisegundos. Cuando la duración lo supera, `observed-process-end` se promueve de INFO a WARN y agrega el par `thresholdMs`. Con `-1` no hay promoción. |

`ToggleLog` es un enum tri-estado (`DEFAULT`/`ON`/`OFF`). El tri-estado existe para que el override local pueda tanto apagar como **encender** un evento apagado globalmente — un boolean solo puede apagar.

Ejemplo con umbral de lentitud:

```java
@ObservedProcess(operacion = "CONSULTAR_SALDO", warnSobreMs = 500)
public Saldo consultar(String cuentaId) { ... }
```

Si la consulta tarda más de 500 ms:

```
WARN observed-process-end operation=CONSULTAR_SALDO method=consultar durationMs=812 thresholdMs=500
```

## Atributos de `@ObservedField`

| Atributo | Tipo | Default | Rol |
|---|---|---|---|
| `name` | `String` | — | Clave del keyValuePair del log. También clave del MDC si `scope = CONTEXT`. No puede coincidir con una cabecera del catálogo. |
| `expression` | `String` | — | Expresión SpEL evaluada con los parámetros del método como variables (`#request`, `#items`). También acepta `#result` para campos sobre el valor de retorno (ver más abajo). |
| `required` | `boolean` | `false` | Con `true`, lanza `IllegalStateException` si la expresión no resuelve un valor válido. |
| `scope` | `ObservedFieldScope` | `EVENT` | Destino además del log, que siempre recibe el campo. `EVENT`: solo el log. `CONTEXT`: también el MDC durante la ejecución. `METRIC`: también como tag de la métrica `plataforma.observed.process` y atributo del span. |
| `mask` | `boolean` | `false` | Con `true`, reemplaza el valor por el string de masking sin evaluar patrones. |

### Campos sobre el resultado (`#result`)

Una expresión que usa la variable `#result` (por ejemplo `"#result.estado"`) se resuelve **después** de ejecutar el método, con el valor de retorno, y aparece solo en `observed-process-end` — nunca en start ni en error (no hay resultado). Permite declarar el estado final en la anotación en vez de emitirlo a mano con `addKeyValue` en el cuerpo del método:

```java
@ObservedProcess(operacion = "CREAR_PROCESO", fields = {
    @ObservedField(name = "id",     expression = "#request.id", required = true),
    @ObservedField(name = "estado", expression = "#result.estado"),
})
public Resultado crear(CrearRequest request) { ... }
```

```
INFO observed-process-start operation=CREAR_PROCESO method=crear id=PRC-42
INFO observed-process-end   operation=CREAR_PROCESO method=crear durationMs=87 id=PRC-42 estado=FINALIZADO
```

Restricciones:

- Un campo con `#result` no puede usar `scope = CONTEXT` (el MDC se abre antes de ejecutar el método). La combinación lanza `IllegalStateException` al construir el plan del método — su primera invocación — con el mensaje "usa #result con scope=CONTEXT".
- El auto-detect de `@PII` no aplica a expresiones con `#result` (no hay parámetro que inspeccionar). Para un campo sensible sobre el resultado, usar `mask = true` explícito.
- Si la expresión falla al evaluar sobre el resultado (por ejemplo un path sobre un retorno `null`), el campo se omite — salvo que sea `required`, en cuyo caso lanza `IllegalStateException`.

## Ciclo del aspecto

```mermaid
sequenceDiagram
    participant C as Caller
    participant A as AspectoProcesoObservado
    participant R as ResolvedorAtributos
    participant M as MotorMascara
    participant O as ObservationRegistry
    participant H as HandlerLogsProcesoObservado
    participant B as Método de negocio

    C->>A: llama método anotado
    A->>R: resolver(proceso, metodo, args)
    R->>M: enmascarar(valor) por cada field
    R-->>A: AtributosResueltos (contexto, evento)
    A->>A: abrir MDC con contexto
    A->>O: Observation.start()
    O->>H: onStart(ctx)
    H-->>H: log observed-process-start
    A->>B: joinPoint.proceed()
    alt sin excepción
      B-->>A: resultado
      A->>R: resolverResultado (campos con result)
      A->>O: outcome=SUCCESS, stop()
      O->>H: onStop(ctx)
      H-->>H: log observed-process-end
    else con excepción
      B-->>A: throw
      A->>O: outcome=ERROR, error, stop()
      O->>H: onStop(ctx)
      H-->>H: log observed-process-error
    end
    A->>A: cerrar MDC
    A-->>C: resultado o throw
```

**Plan cacheado por método.** Todo lo derivable de `(Method, anotación)` — parseo SpEL, validación de nombres, choque con el catálogo, detección de `@PII`, detección de `#result` — se calcula una sola vez por método y se cachea en `ResolvedorAtributos`. Por invocación solo se evalúan las expresiones y se validan los valores. Los errores de declaración (nombre inválido, colisión con el catálogo, `#result` con `scope = CONTEXT`) aparecen en la primera invocación del método, no en cada una.

## Casos borde

### Self-invocation

Spring AOP proxya el bean. Una llamada `this.metodo()` desde otro método de la misma clase no pasa por el proxy y el aspecto no dispara.

```java
@Service
public class Facade {

  public void publica() {
    this.privado(); // NO dispara el aspecto
  }

  @ObservedProcess(operacion = "PRIVADO")
  public void privado() { ... }
}
```

Solución: extraer el método a un colaborador público (otro bean) o usar self-injection (inyectar el propio bean y llamar a través del proxy). La self-invocation no es detectable estáticamente, así que el validador de arranque (ver abajo) no la reporta.

### Método `private`, `static` o `final`

Spring AOP con proxy dinámico solo intercepta métodos `public` no-`final` de instancia. Un método `private`, `static` o `final` anotado con `@ObservedProcess` no dispara el aspecto y no produce logs.

Para evitar el no-op silencioso, el starter registra `ValidadorProcesosObservados`: al arrancar recorre los beans y detecta anotaciones sobre métodos no interceptables. El modo se configura con `plataforma.observabilidad.aspecto.validar-interceptables`:

- `warn` (default): emite un WARN por cada método afectado.
- `fail`: aborta el arranque con `BeanCreationException`.
- `off`: desactiva la validación.

Salidas: extraer el método a un colaborador público o eliminar la anotación.

### Método `void`

El aspecto funciona sin cambios. El log `observed-process-end` sale con `durationMs`. No hay valor de retorno para reportar: un `@ObservedField` con `#result` resuelve `null` y se omite (o lanza `IllegalStateException` si es `required`).

### Excepción

El aspecto captura, agrega los tags `outcome=ERROR` y `exception.family`, y hace re-throw. El log `observed-process-error` incluye:

- `error.type`: nombre simple de la clase de la excepción. La clave sigue las OTel Semantic Conventions; se usa el nombre simple por cardinalidad (el stack completo viaja igual como `cause`).
- `errorOriginClass`, `errorOriginMethod`, `errorOriginLine`: primer frame del stack que no pertenece a JDK, Spring, AspectJ o al starter. Estas claves se conservan deliberadamente con su nombre propio, igual que `operation`, `method` y `durationMs`.
- La excepción como `cause` del evento SLF4J.

### Clase no es bean Spring

**Warning.** `@ObservedProcess` solo funciona sobre beans administrados por Spring (`@Component`, `@Service`, `@Repository`, `@Controller`). Una clase instanciada con `new` no dispara el aspecto.

### Sin `ObservationRegistry` en el contexto

El aspecto sigue emitiendo logs. No produce métricas ni spans. El starter loguea WARN al arrancar:

```
[plataforma-observability] No hay ObservationRegistry en el contexto. El aspecto @ObservedProcess
emite logs pero NO produce metricas ni spans OpenTelemetry.
```

Solución: agregar `spring-boot-starter-actuator`.

### Nombre de campo restringido

`PoliticaCamposObservabilidadPredeterminada` rechaza nombres como `authorization`, `password`, `token`, `payload`, `body`. Un `@ObservedField(name = "password", ...)` lanza `IllegalStateException` al ejecutar el método. Ver [propiedades](../configuracion/properties.md) para reemplazar la política default.

### Nombre de campo colisiona con cabecera del catálogo

El aspecto rechaza fields cuyo nombre está en el catálogo (`X-CORRELACION-ID`, `X-ID-EVENTO`, adicionales del consumer). Esas cabeceras las administra el filtro HTTP o el propio aspecto via `operacion`/`idEvento`.

### `idEvento` no cumple patrón del catálogo

El default del starter valida `^[A-Z][A-Z0-9_]{0,127}$` para `X-ID-EVENTO`. Un `@ObservedProcess(idEvento = "notificacion")` (minúsculas) lanza `IllegalStateException` al primer llamado. Usar `UPPER_SNAKE_CASE`.

### `scope = CONTEXT` en un método bajo carga

El scope es aditivo: el campo va al MDC durante toda la ejecución **y** además como keyValuePair de los logs del aspecto. Todos los logs del método (incluidos los que emite código llamado) lo incluyen via MDC. Usar con criterio: contamina el resto del log si el valor es específico del evento y no del contexto.

### `scope = METRIC` y la cardinalidad

El campo se agrega como `lowCardinalityKeyValue` de la observación, así que termina siendo **tag de la métrica `plataforma.observed.process`** y atributo del span, además de aparecer en el log.

```java
@ObservedProcess(
    operacion = "ENVIAR_ARCHIVO",
    idEvento = "ARCHIVO_ENVIADO",
    fields = {
        @ObservedField(name = "institucion", expression = "#request.institucion",
                       scope = ObservedFieldScope.METRIC),
        @ObservedField(name = "estado", expression = "#result.estado",
                       scope = ObservedFieldScope.METRIC),
        @ObservedField(name = "archivo", expression = "#request.nombreArchivo")
    })
public Resultado enviar(EnvioRequest request) { ... }
```

Con eso, `plataforma.observed.process` queda etiquetada por `operation`, `outcome`, `institucion` y `estado`: se puede preguntar "cuántos envíos al destino terminaron rechazados esta semana" sin contar líneas de log. El campo `archivo` se queda en el log, que es donde corresponde un identificador.

**El valor debe ser de baja cardinalidad**: un enum, un tipo de proceso, un estado. Cada valor distinto crea una serie temporal nueva en el backend. Un `scope = METRIC` sobre un folio o un nombre de archivo es el error caro que el [guardrail de cardinalidad](metricas-y-trazas-custom.md) intenta atrapar — pero el guardrail actúa por el nombre del tag, así que un nombre inocente con valores explosivos pasa igual. La responsabilidad del diseño es de quien anota.

Un campo `#result` **sí** puede usar `scope = METRIC` (a diferencia de `CONTEXT`): el tag se agrega antes de cerrar la observación, así que el timer lo registra. Es la forma correcta de etiquetar por estado final.

## Cómo interactúa con el MDC

El aspecto abre el MDC **antes** de crear la `Observation`. El orden asegura que el log `observed-process-start` ya ve la correlación y el evento. Al terminar, el `try-with-resources` restaura el MDC al estado previo.

Ver [MDC y correlación](../conceptos/mdc-y-correlacion.md) para el detalle de propagación entre hilos.

## Warning

`@ObservedProcess` solo funciona sobre beans Spring. En librerías que se instancian con `new`, o en clases utilitarias estáticas, el aspecto no dispara. Para instrumentar bloques dentro de código no-Spring, usar `ContextoObservabilidad.abrir(...)` y crear la `Observation` a mano.

## Enlaces

- [MDC y correlación](../conceptos/mdc-y-correlacion.md)
- [Micrometer Observation](../conceptos/micrometer-observation.md)
- [Masking de PII](masking-pii.md)
- [Cabeceras HTTP y catálogo](cabeceras-http.md)
