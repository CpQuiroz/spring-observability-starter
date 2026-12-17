[← Documentación](../README.md)

# Métricas y trazas custom

Esta guía cubre cómo un consumer agrega sus propias métricas de negocio y sus propios spans, más allá de lo que el starter instrumenta automáticamente.

El starter **no expone una API propia para esto**: se usa Micrometer directo, que es la API estándar de Spring Boot 3. Lo que el starter aporta es que el `MeterRegistry`, el `ObservationRegistry` y el `Tracer` ya vienen configurados y exportando por OTLP al Collector, con `service.name` y `deployment.environment.name` puestos.

## Antes de escribir código: qué ya tienes gratis

Revisar esta lista evita instrumentar dos veces lo mismo:

- **Duración y conteo de un método de negocio** → `@ObservedProcess` ya produce el timer `plataforma.observed.process` con tags `operation` y `outcome`, y su span correspondiente. Un timer incluye el contador: "cuántas veces falló la operación X" ya es consultable.
- **Requests HTTP entrantes** → Actuator instrumenta `http.server.requests` y crea el span del request.
- **Llamadas HTTP salientes (Feign, RestClient, WebClient)** → Micrometer las instrumenta y propaga `traceparent` sola.
- **JVM, pools de conexión, caches** → métricas automáticas de Actuator.

Lo que sí falta y hay que declarar a mano: **contadores de ítems de negocio** (archivos descargados, registros rechazados), **magnitudes** (bytes, montos, tamaños de lote), **valores instantáneos** (profundidad de una cola) y **spans de tramos internos** que quieras ver separados dentro de una operación.

Un caso intermedio que no necesita código: agregar una **dimensión de negocio a la métrica del proceso** (por ejemplo institución o estado final) se declara en la anotación con `@ObservedField(scope = ObservedFieldScope.METRIC)`. Ver [`@ObservedProcess`](observed-process.md).

## Métricas custom

### Patrón canónico

Inyectar `MeterRegistry` y declarar los instrumentos **una vez, como campo**. Crearlos en cada llamada funciona (Micrometer deduplica por nombre y tags) pero paga un lookup innecesario en el camino caliente.

```java
@Component
public class DescargadorArchivosExternos {

    private final Counter descargados;
    private final Counter fallidos;
    private final DistributionSummary tamano;

    public DescargadorArchivosExternos(MeterRegistry registry) {
        this.descargados = Counter.builder("plataforma.archivos.descargados")
            .description("Archivos descargados desde el SFTP del proveedor")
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

    @ObservedProcess(operacion = "DESCARGAR_ARCHIVOS", idEvento = "ARCHIVOS_DESCARGADOS")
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

Notar la división de responsabilidades: `@ObservedProcess` mide **la corrida completa** (cuántas veces se ejecutó el proceso y cuánto tardó); los contadores miden **los ítems dentro de cada corrida**. Son preguntas distintas y ninguna reemplaza a la otra.

### Qué instrumento usar

| Necesidad | Instrumento | Ejemplo |
|---|---|---|
| Contar eventos que solo suman | `Counter` | archivos descargados, mensajes rechazados |
| Medir una magnitud que no es tiempo | `DistributionSummary` | bytes por archivo, registros por lote |
| Medir duración de un tramo interno | `Timer` | tiempo del SFTP separado del parseo |
| Valor instantáneo que sube y baja | `Gauge` | profundidad de cola, archivos pendientes |
| Trabajos en curso ahora mismo | `LongTaskTimer` | procesos batch activos |

### Nombres

Convención Micrometer: minúsculas separadas por puntos, jerarquía de lo general a lo específico, prefijo `plataforma.` para lo propio del ecosistema.

```
plataforma.archivos.descargados
plataforma.archivos.tamano
plataforma.proceso.registros
```

La unidad va en `baseUnit(...)`, no en el nombre. Micrometer traduce el nombre a la convención del backend al exportar (Prometheus reemplaza `.` por `_` y agrega sufijos; OTLP lo deja tal cual).

### Tags: la regla de cardinalidad

Cada combinación única de tags crea una **serie temporal** independiente, que ocupa memoria en el proceso y cuesta dinero en el backend. Un tag solo es válido si sus valores forman un conjunto **cerrado, conocido y pequeño** (decenas, no miles).

```java
// SÍ: 'origen' es un enum de instituciones, 'resultado' es OK/ERROR
registry.counter("plataforma.archivos.descargados",
        "origen", origen.name(),
        "resultado", "OK").increment();

// NO: cardinalidad ilimitada, una serie temporal por archivo
registry.counter("plataforma.archivos.descargados", "archivo", nombreArchivo).increment();
```

Nunca como tag de métrica: nombres de archivo, `X-CORRELACION-ID`, RUT, números de operación, timestamps, URIs con path params. Esos identificadores van al **log** y al **span**, que sí están diseñados para llevarlos.

### Guardrail de cardinalidad

El starter registra un `MeterFilter` que intercepta cada métrica al registrarse y **remueve los tags cuyo nombre delata un identificador**, antes de que lleguen a generar series ilimitadas.

Actúa por el **nombre del tag**, no por el valor: no puede adivinar por el valor, porque solo ve el primer registro. La comparación normaliza mayúsculas y separadores, así que `X-CORRELACION-ID`, `correlacion_id` y `correlacionId` se detectan igual. Fragmentos vetados por defecto: `correlacion`, `correlation`, `traceid`, `spanid`, `requestid`, `sessionid`, `userid`, `uuid`, `idoperacion`, `operationid`, `nombrearchivo`, `filename`, `rut`, `email`, `telefono`, `tarjeta`, `timestamp`.

Con el modo default (`sanitizar`), este código:

```java
registry.counter("plataforma.archivos.descargados", "archivo", nombreArchivo).increment();
```

registra la métrica **sin** el tag `archivo` y emite un WARN una vez por métrica afectada:

```
WARN [plataforma-observability] La metrica plataforma.archivos.descargados declara tags de alta
cardinalidad [archivo] y fueron removidos: cada valor distinto crea una serie temporal nueva.
Los identificadores van a los logs y a los spans, no a las metricas.
```

Tres modos, en `plataforma.observabilidad.metricas.cardinalidad.modo`:

- **`sanitizar`** (default): remueve el tag, conserva la métrica, avisa. Protege la factura sin perder la señal.
- **`warn`**: no toca nada, solo advierte. Útil para diagnosticar un servicio ya desplegado antes de cambiarle el comportamiento.
- **`off`**: desactiva el guardrail.

La lista de fragmentos se puede reemplazar completa con `plataforma.observabilidad.metricas.cardinalidad.fragmentos-prohibidos`, y existe un tope duro opcional de métricas distintas por proceso (`max-metricas`) como red de último recurso ante una explosión que el filtro por nombre no alcance a detectar.

**Lo que el guardrail no puede hacer**: detectar un tag con nombre inocente y valores explosivos (`"tipo", folioDelArchivo`). El diseño sigue siendo responsabilidad de quien escribe la métrica; el filtro atrapa el error declarado, no el disfrazado.

### La trampa del `Gauge`

Micrometer guarda una **referencia débil** al objeto que observa. Si el objeto queda sin referencias fuertes, el recolector se lo lleva y el gauge empieza a reportar `NaN` en silencio.

```java
// Correcto: 'colaPendientes' es un campo con vida larga del bean
Gauge.builder("plataforma.archivos.pendientes", colaPendientes, Collection::size)
     .register(registry);
```

Un gauge sobre una variable local o sobre un objeto temporal es un bug silencioso.

### Procesos batch: el intervalo de exportación

Las métricas se exportan **por intervalo** (`management.otlp.metrics.export.step`, un minuto por defecto), no evento por evento. Un job corto puede terminar antes del primer push.

Micrometer lo cubre parcialmente: el registry hace una última publicación al cerrarse y Spring Boot cierra los registries en el shutdown del contexto, así que **un job que termina limpiamente sí exporta su última ventana**. Lo que rompe esa garantía es un `System.exit()` abrupto, un `SIGKILL` sin período de gracia, o un contenedor que el orquestador mata sin esperar.

Para jobs cortos:

```yaml
management:
  otlp:
    metrics:
      export:
        step: 10s
```

Y asegurar que el `terminationGracePeriodSeconds` del pod dé aire al shutdown. Si un proceso batch necesita evidencia de auditoría, esa evidencia son los **logs**, no las métricas: las métricas son para tendencia y alertas.

## Trazas custom

### Opción 1 (recomendada): Observation API

Produce **span y métrica de la misma instrumentación**, igual que `@ObservedProcess`. Es la forma idiomática en Spring Boot 3 y la que conviene por defecto para un tramo con nombre propio.

```java
@Component
public class ProcesadorArchivo {

    private final ObservationRegistry observationRegistry;

    public ProcesadorArchivo(ObservationRegistry observationRegistry) {
        this.observationRegistry = observationRegistry;
    }

    public Resultado procesar(Archivo archivo) {
        return Observation.createNotStarted("plataforma.archivo.parseo", observationRegistry)
            .lowCardinalityKeyValue("formato", archivo.formato().name())
            .highCardinalityKeyValue("archivo.nombre", archivo.nombre())
            .observe(() -> parser.parsear(archivo));
    }
}
```

La distinción entre los dos tipos de key-value es exactamente la respuesta al problema de cardinalidad:

- **`lowCardinalityKeyValue`** → va al **span y a la métrica**. Solo valores acotados.
- **`highCardinalityKeyValue`** → va **solo al span**. Aquí sí pueden ir el nombre del archivo, el ID de la operación o el folio.

`observe(...)` acepta un `Supplier` o un `Runnable`, abre y cierra el scope, y marca el error si la lambda lanza.

### Opción 2: `Tracer` para un span sin métrica

Cuando solo quieres el tramo en la traza y no una métrica nueva:

```java
@Component
public class ClienteSftp {

    private final Tracer tracer;   // io.micrometer.tracing.Tracer

    public Archivo bajar(String remoto) {
        Span span = tracer.nextSpan().name("sftp.download");
        try (Tracer.SpanInScope scope = tracer.withSpan(span.start())) {
            span.tag("archivo.remoto", remoto);
            Archivo archivo = sftp.get(remoto);
            span.tag("archivo.bytes", String.valueOf(archivo.pesoBytes()));
            return archivo;
        } catch (Exception e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }
}
```

`nextSpan()` crea un hijo del span activo, así que el tramo queda anidado dentro de la operación en curso. El `finally` con `end()` es obligatorio: un span sin cerrar nunca se exporta y deja la traza incompleta.

### Agregar atributos al span actual

Sin crear uno nuevo, para enriquecer el span que ya abrió `@ObservedProcess` o el filtro HTTP:

```java
Span actual = tracer.currentSpan();
if (actual != null) {
    actual.tag("registros.procesados", String.valueOf(total));
}
```

El chequeo de `null` importa: sin trazas habilitadas o fuera de un contexto instrumentado, `currentSpan()` devuelve `null`.

### Correlación con los logs

No hay que hacer nada: `traceId` y `spanId` ya están en el MDC durante todo el span, así que cualquier `log.info(...)` dentro del tramo sale correlacionado, en consola y en OTLP. Ver [Correlación y trace context](correlacion-y-trace.md).

## La diferencia que conviene tener grabada

Lo que está **prohibido** en métricas está **permitido** en trazas:

- Una métrica es una serie temporal agregada: cada valor distinto de tag multiplica el costo. Los identificadores la destruyen.
- Un span es un evento individual con atributos: llevar el nombre del archivo, el folio o el RUT enmascarado es exactamente para lo que sirve, y es lo que permite responder "qué pasó con *esta* transacción".

Por eso `lowCardinalityKeyValue` y `highCardinalityKeyValue` existen como métodos separados.

## Casos borde

### Un span por ítem en un lote grande

Crear un span dentro de un bucle que procesa 10.000 registros genera 10.000 spans para una sola operación: infla la traza, satura el Collector y hace la vista inutilizable. Para lotes, medir el conjunto (un span para el lote, con `registros.procesados` como atributo) y usar contadores para el detalle.

### La métrica custom no aparece con el tag `service.name`

Probablemente se está usando `Metrics.globalRegistry` en vez del `MeterRegistry` inyectado por Spring. Los customizers del starter aplican al bean gestionado. Ver [Tag `service.name`](tag-service-name.md).

### El span custom no aparece en la traza

Tres causas habituales: falta el `span.end()` en un `finally`; el span se creó en otro hilo sin propagar el contexto (ver [Propagación de salida](propagacion-salida.md)); o la exportación de trazas está apagada (`management.otlp.tracing.export.enabled`).

### El span custom aparece huérfano, sin padre

`tracer.nextSpan()` toma como padre el span activo del hilo actual. Si se llama fuera de un contexto instrumentado (por ejemplo en un hilo propio sin decorador de contexto), nace como raíz de una traza nueva.

### El contador se resetea al reiniciar el pod

Es el comportamiento esperado: los contadores son acumulativos **por proceso**. El backend maneja los reinicios al calcular tasas (`rate(...)` en PromQL). No intentar persistir contadores entre reinicios.

## Enlaces

- [`@ObservedProcess` y `@ObservedField`](observed-process.md) — instrumentación declarativa de métodos de negocio.
- [Tag global `service.name` en métricas](tag-service-name.md) — tags comunes y guía de cardinalidad.
- [Micrometer Observation](../conceptos/micrometer-observation.md) — el modelo detrás de la Observation API.
- [Correlación y trace context](correlacion-y-trace.md) — `traceId`, `spanId` y su relación con el MDC.
- [OpenTelemetry (OTLP)](../integracion/otlp.md) — cómo salen las señales hacia el Collector.
