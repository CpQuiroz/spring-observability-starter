[← Documentación](../README.md)

# Métricas con anotaciones

Una métrica responde **"cuánto y con qué frecuencia"** sobre una población de eventos: cuántas cotizaciones se rechazaron esta semana, cuánto tarda el percentil 95 de una operación, cuántos archivos quedaron pendientes. Es una serie temporal agregada, barata de consultar y barata de retener.

Lo que una métrica **no** responde es "qué pasó con *esta* transacción". Para eso están el log y el span.

Esta guía cubre qué métricas produce el starter sin que nadie escriba código, cómo agregarles dimensiones desde la anotación, y cómo declarar métricas propias sin arruinar la factura del backend.

---

## Qué tienes sin escribir código

Revisar esta lista antes de instrumentar evita medir dos veces lo mismo:

| Métrica | Qué mide | De dónde sale |
|---|---|---|
| `plataforma.observed.process` | Duración y conteo de cada método `@ObservedProcess` | El aspecto del starter |
| `http.server.requests` | Duración, conteo y estado de los requests entrantes | Actuator |
| Métricas de clientes HTTP salientes | Llamadas de Feign, `RestClient` y `WebClient` | Micrometer |
| `jvm.*`, `process.*`, `system.*` | Heap, GC, hilos, descriptores, CPU | Actuator |
| Pools de conexión y caches | Conexiones activas, hit ratio | Actuator |

Todo eso llega porque el starter declara `spring-boot-starter-actuator` como dependencia `api`. El starter no habilita ni nombra ninguna de esas métricas: son las autoconfiguraciones estándar de Boot.

Lo que sí hay que declarar a mano: **contadores de ítems de negocio** (archivos descargados, registros rechazados), **magnitudes** (bytes, montos, tamaños de lote), **valores instantáneos** (profundidad de una cola) y **duraciones de tramos internos** que quieras ver por separado.

---

## `plataforma.observed.process`

Es la métrica que produce `@ObservedProcess`. Un `Timer`, así que incluye conteo y duración: "cuántas veces falló la operación X" y "cuánto tardó el percentil 95" son la misma métrica.

El starter no la crea directamente. El aspecto crea una `Observation` de Micrometer y el `DefaultMeterObservationHandler` — registrado por Boot — la convierte en el timer. Ese desacople es lo que permite que la misma instrumentación produzca también el span.

### Tags

| Tag | Valores | Origen |
|---|---|---|
| `operation` | El valor declarado en la anotación | `@ObservedProcess.operation` |
| `outcome` | `SUCCESS` o `ERROR` | El aspecto |
| `exception.family` | Nombre simple de la excepción, solo en el camino de error | El aspecto |
| `service.name` | El valor de `spring.application.name` | Tag global del starter |
| *(dimensiones propias)* | | `@ObservedField(scope = METRIC)` |

Lo que **no** es tag, deliberadamente: la clase interceptada. Su cardinalidad no está acotada por nada y `operation` ya identifica el proceso.

### Cómo se ve

```
$ curl localhost:8081/actuator/metrics/plataforma.observed.process
```

```json
{
  "name": "plataforma.observed.process",
  "measurements": [
    { "statistic": "COUNT", "value": 1284 },
    { "statistic": "TOTAL_TIME", "value": 182.44 },
    { "statistic": "MAX", "value": 0.812 }
  ],
  "availableTags": [
    { "tag": "operation", "values": ["RECIBIR_COTIZACION", "REGISTRAR_PROCESO"] },
    { "tag": "outcome",   "values": ["SUCCESS", "ERROR"] },
    { "tag": "service.name", "values": ["srv-cotizaciones"] }
  ]
}
```

---

## Dimensiones sin escribir código

Agregar una dimensión de análisis a la métrica del proceso no necesita `MeterRegistry` ni código: se declara en la anotación con `scope = METRIC`.

```java
@ObservedProcess(
    operation = "ENVIAR_ARCHIVO",
    eventId = "ARCHIVO_ENVIADO",
    fields = {
      @ObservedField(name = "institucion", expression = "#solicitud.institucion",
                     scope = ObservedFieldScope.METRIC),
      @ObservedField(name = "estado",      expression = "#result.estado",
                     scope = ObservedFieldScope.METRIC),
      @ObservedField(name = "archivo",     expression = "#solicitud.nombreArchivo")
    })
public Resultado enviar(EnvioRequest solicitud) { ... }
```

Con eso, la métrica queda etiquetada por `operation`, `outcome`, `institucion` y `estado`:

```
plataforma.observed.process{operation="ENVIAR_ARCHIVO", outcome="SUCCESS", institucion="PROVEEDOR_A", estado="ACEPTADO", service.name="srv-archivos"}
```

Ahora "cuántos envíos al destino terminaron rechazados esta semana" es una consulta de una línea, no un conteo de líneas de log.

El campo `archivo` se quedó sin scope a propósito: es un identificador y su lugar es el log.

Dos detalles del scope `METRIC`:

- **Es aditivo sobre el log, no sustitutivo.** `institucion` y `estado` aparecen igual como `keyValuePair` de los eventos. El scope agrega un destino, no lo cambia. La matriz completa está en [Logging con anotaciones](logging-con-anotaciones.md#los-scopes-no-son-niveles-anidados).
- **Funciona sobre `#result`.** El tag se agrega antes de cerrar la observación, así que el timer lo registra. Es la forma correcta de etiquetar por estado final — y a diferencia de `CONTEXT`, aquí sí es una combinación válida.

---

## La regla de cardinalidad

Cada combinación única de tags crea una **serie temporal** independiente: ocupa memoria en el proceso y cuesta dinero en el backend. Un tag solo es válido si sus valores forman un conjunto **cerrado, conocido y pequeño** — decenas, no miles.

```java
// SÍ: 'origen' es un enum de instituciones, 'resultado' es OK o ERROR
registry.counter("plataforma.archivos.descargados", "origen", origen.name(), "resultado", "OK").increment();

// NO: una serie temporal nueva por cada archivo, para siempre
registry.counter("plataforma.archivos.descargados", "archivo", nombreArchivo).increment();
```

Nunca como tag de métrica: nombres de archivo, `X-CORRELACION-ID`, RUT, números de operación, timestamps, URIs con parámetros de path. Esos identificadores van al **log** y al **span**, que sí están diseñados para llevarlos.

### El guardrail

El starter registra un filtro que intercepta cada métrica al registrarse y **remueve los tags cuyo nombre delata un identificador**.

Actúa por el **nombre del tag**, no por el valor: cuando la métrica se registra solo se ve el primer valor, que no dice nada sobre cuántos vendrán. La comparación normaliza mayúsculas y separadores — quita `-`, `_` y `.` — así que `X-CORRELACION-ID`, `correlacion_id` y `correlacionId` se detectan igual, y busca por substring, de modo que `idCorrelacionOrigen` también.

Fragmentos vetados por defecto:

```
correlacion   correlation   traceid    spanid       requestid
sessionid     userid        uuid       idoperacion  operationid
nombrearchivo filename      rut        email        telefono
tarjeta       timestamp
```

Con el modo default, este código:

```java
registry.counter("plataforma.archivos.descargados", "archivo", nombreArchivo).increment();
```

registra la métrica **sin** el tag `archivo` y avisa una vez por combinación de métrica y tags detectados:

```
WARN [plataforma-observability] La metrica plataforma.archivos.descargados declara tags de alta
cardinalidad [archivo] y fueron removidos: cada valor distinto crea una serie temporal
nueva. Los identificadores van a los logs y a los spans, no a las metricas. Para
diagnosticar sin remover, usa plataforma.observability.metrics.cardinality.mode=warn.
```

### Los tres modos

| Modo | Comportamiento | Cuándo |
|---|---|---|
| `sanitize` (default) | Remueve el tag, conserva la métrica, avisa | Siempre, salvo que haya una razón |
| `warn` | No toca nada, solo advierte | Diagnosticar un servicio ya desplegado antes de cambiarle el comportamiento |
| `off` | Desactiva el guardrail | Un servicio que gestiona su cardinalidad por otros medios |

```yaml
plataforma:
  observability:
    metrics:
      cardinality:
        mode: sanitize
        forbidden-fragments: [correlacion, folio, poliza]
        max-meters: 500
```

`forbidden-fragments` **reemplaza** la lista interna, no se suma a ella. Una lista custom de tres elementos deja de proteger contra `rut`, `email` y los otros catorce: si el objetivo es agregar, hay que repetir los que se quieren conservar.

`max-meters` es un tope duro de métricas distintas por proceso, como red de último recurso ante una explosión que el filtro por nombre no alcance a detectar. Sin la property, no hay tope.

### Lo que el guardrail no puede hacer

Detectar un tag con nombre inocente y valores explosivos:

```java
registry.counter("plataforma.procesos", "tipo", folioDelArchivo).increment();
```

`tipo` no coincide con ningún fragmento vetado, así que pasa. El filtro atrapa el error declarado, no el disfrazado. El diseño sigue siendo responsabilidad de quien escribe la métrica.

---

## Métricas propias

### El patrón

Inyectar `MeterRegistry` y declarar los instrumentos **una vez, como campo**. Crearlos en cada llamada funciona — Micrometer deduplica por nombre y tags — pero paga un lookup innecesario en el camino caliente.

```java
@Component
public class DescargadorArchivos {

  private final Counter descargados;
  private final Counter fallidos;
  private final DistributionSummary tamano;

  public DescargadorArchivos(MeterRegistry registry) {
    this.descargados = Counter.builder("plataforma.archivos.descargados")
        .description("Archivos descargados desde el SFTP")
        .tag("origen", "PROVEEDOR_A")
        .register(registry);
    this.fallidos = Counter.builder("plataforma.archivos.descargados.error")
        .tag("origen", "PROVEEDOR_A")
        .register(registry);
    this.tamano = DistributionSummary.builder("plataforma.archivos.tamano")
        .description("Tamaño de cada archivo descargado")
        .baseUnit("bytes")
        .register(registry);
  }

  @ObservedProcess(operation = "DESCARGAR_ARCHIVOS", eventId = "ARCHIVOS_DESCARGADOS")
  public List<Archivo> descargar() {
    List<Archivo> archivos = new ArrayList<>();
    for (String remoto : sftp.listar()) {
      try {
        Archivo archivo = sftp.bajar(remoto);
        descargados.increment();
        tamano.record(archivo.pesoBytes());
        archivos.add(archivo);
      } catch (SftpException e) {
        fallidos.increment();
        log.warn("Falló la descarga de {}", remoto, e);
      }
    }
    return archivos;
  }
}
```

La división de responsabilidades del ejemplo es la que conviene repetir: `@ObservedProcess` mide **la corrida completa** — cuántas veces se ejecutó y cuánto tardó; los contadores miden **los ítems dentro de cada corrida**. Son preguntas distintas y ninguna reemplaza a la otra.

### Qué instrumento usar

| Necesidad | Instrumento | Ejemplo |
|---|---|---|
| Contar eventos que solo suman | `Counter` | archivos descargados, mensajes rechazados |
| Medir una magnitud que no es tiempo | `DistributionSummary` | bytes por archivo, registros por lote |
| Medir la duración de un tramo interno | `Timer` | el tiempo del SFTP separado del parseo |
| Valor instantáneo que sube y baja | `Gauge` | profundidad de cola, archivos pendientes |
| Trabajos en curso ahora mismo | `LongTaskTimer` | procesos batch activos |

### Nombres

Convención de Micrometer: minúsculas separadas por puntos, de lo general a lo específico, con prefijo `plataforma.` para lo propio del ecosistema.

```
plataforma.archivos.descargados
plataforma.archivos.tamano
plataforma.proceso.registros
```

La unidad va en `baseUnit(...)`, no en el nombre. Micrometer traduce el nombre a la convención de cada backend al exportar.

### La trampa del `Gauge`

Micrometer guarda una **referencia débil** al objeto que observa. Si el objeto queda sin referencias fuertes, el recolector se lo lleva y el gauge empieza a reportar `NaN` en silencio — sin error, sin log, sin nada.

```java
// Correcto: 'colaPendientes' es un campo con vida larga del bean
Gauge.builder("plataforma.archivos.pendientes", colaPendientes, Collection::size).register(registry);
```

Un gauge sobre una variable local o sobre un objeto temporal es un bug que no se manifiesta hasta que el gráfico está vacío.

---

## Exportación por OTLP

```yaml
management:
  otlp:
    metrics:
      export:
        url: http://otel-collector:4318/v1/metrics
        step: 60s
```

El starter fija `management.otlp.metrics.export.timeout: 5s` con la precedencia más baja posible; cualquier valor del consumer gana.

### Procesos batch y el intervalo

Las métricas se exportan **por intervalo**, no evento por evento. Un job corto puede terminar antes del primer push.

Micrometer lo cubre parcialmente: el registry hace una última publicación al cerrarse, y Boot cierra los registries en el shutdown del contexto. Un job que termina limpiamente **sí exporta su última ventana**. Lo que rompe esa garantía es un `System.exit()` abrupto, un `SIGKILL` sin período de gracia, o un contenedor que el orquestador mata sin esperar.

Para jobs cortos, bajar el intervalo y darle aire al shutdown:

```yaml
management:
  otlp:
    metrics:
      export:
        step: 10s
```

Y si un proceso batch necesita evidencia de auditoría, esa evidencia son los **logs**, no las métricas. Las métricas son para tendencia y alertas.

---

## Casos borde

### La métrica custom no tiene el tag `service.name`

Casi siempre significa que se está usando `Metrics.globalRegistry` en vez del `MeterRegistry` inyectado por Spring. Los customizers del starter aplican al bean gestionado, no al registry estático global.

### El contador se resetea al reiniciar el pod

Es el comportamiento esperado: los contadores son acumulativos **por proceso**. El backend maneja los reinicios al calcular tasas. No hay que persistir contadores entre reinicios.

### Un tag desapareció de la métrica

El guardrail lo removió. Buscar el WARN de `[plataforma-observability]` en el log de arranque o de la primera invocación. Si el tag es legítimo y su nombre coincide por accidente con un fragmento vetado, la salida es `forbidden-fragments` con la lista completa que sí se quiere.

### La métrica aparece en `/actuator/metrics` pero no en el backend

Es un problema de exportación, no de instrumentación. Revisar que `management.otlp.metrics.export.url` apunte al Collector y que el proceso viva más que un intervalo de `step`.

---

## Enlaces

- [Logging con anotaciones](logging-con-anotaciones.md) — los scopes de `@ObservedField` y el resto de la anotación.
- [Trazas con anotaciones](trazas-con-anotaciones.md) — dónde sí van los identificadores.
- [Tag global `service.name`](../funcionalidades/tag-service-name.md) — el customizer y sus implicancias.
- [OpenTelemetry (OTLP)](../integracion/otlp.md) — cómo salen las señales hacia el Collector.
- [Properties](../configuracion/properties.md) — referencia de `plataforma.observability.metrics.*`.
