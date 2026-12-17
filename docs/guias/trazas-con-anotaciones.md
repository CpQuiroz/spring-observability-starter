[← Documentación](../README.md)

# Trazas con anotaciones

Una traza responde **"qué pasó con esta transacción"**: por qué servicios pasó, en qué orden, cuánto tardó cada tramo y dónde se rompió. Es un evento individual con atributos, no una agregación.

Esa diferencia con las métricas define la regla más útil de todo el modelo: **lo que está prohibido en una métrica está permitido en un span**. Un identificador como tag de métrica crea una serie temporal por cada valor y arruina el backend; ese mismo identificador como atributo de span es exactamente para lo que el span existe.

---

## El span de `@ObservedProcess`

La misma anotación que produce los logs y la métrica produce el span. No hay que configurar nada más.

```java
@ObservedProcess(operation = "RECIBIR_COTIZACION", eventId = "COTIZACION_RECIBIDA")
public CotizacionAceptada ejecutar(CotizacionRequest solicitud) { ... }
```

| Propiedad del span | Valor |
|---|---|
| Nombre | `recibir_cotizacion` |
| Atributos | `operation`, `outcome`, `exception.family` (solo en error), y los `@ObservedField` con `scope = METRIC` |
| Padre | El span activo del hilo — el del request HTTP, el del mensaje consumido, o ninguno |
| Estado de error | Marcado cuando el método lanza |

### Por qué el nombre va en minúsculas

Micrometer deriva el nombre del span insertando un guion antes de cada mayúscula. Una operación en `UPPER_SNAKE_CASE` produciría esto en el backend de trazas:

```
r-e-g-i-s-t-r-a-r_-p-r-o-c-e-s-o
```

El aspecto normaliza el nombre a minúsculas antes de entregarlo, así que el span sale legible. El tag `operation` conserva el valor original del dominio, de modo que las consultas por operación no cambian.

---

## Cómo se ve una traza real

El [ejemplo ejecutable](https://github.com/CpQuiroz/spring-observability-starter/blob/main/ejemplo/README.md) levanta dos servicios que se llaman entre sí. Un request produce esto:

```
traceId 4bf92f3577b34da6a3ce929d0e0e4736                            ├──────────────────────── 214 ms
│
├─ POST /cotizaciones                    srv-cotizaciones           ├──────────────────────── 214 ms
│  └─ recibir_cotizacion                 srv-cotizaciones            ├─────────────────────── 208 ms
│     └─ POST /procesos                  srv-cotizaciones               ├──────────────────── 142 ms
│        └─ registrar_proceso            srv-procesos                    ├───────────────── 128 ms
```

Cuatro spans, dos servicios, un `traceId`. Los dos spans del medio los produce el aspecto; los dos de los extremos, la instrumentación automática de Spring.

Con eso se lee de un vistazo que el tiempo se va en la llamada al segundo servicio, y no en el primero.

---

## Propagación entre servicios

Para que la traza cruce un salto, el contexto tiene que viajar en el mensaje o en el request. El starter propaga dos cosas a la vez:

- **El trace context W3C** (`traceparent`, `tracestate`) — el estándar que entiende cualquier backend de trazas.
- **Las cabeceras del catálogo** (`X-CORRELACION-ID`, `X-ID-EVENTO`, las adicionales del consumer) — el contrato de correlación del ecosistema, que sobrevive incluso donde no hay trazas habilitadas.

Los dos mecanismos son complementarios y ninguno reemplaza al otro. Un servicio con trazas apagadas sigue correlacionando por la cabecera; un servicio de otro proveedor que solo entiende W3C sigue viendo la traza.

### OpenFeign

Automático, sin configuración. El starter registra un `RequestInterceptor` que agrega las cabeceras propagables y el `traceparent` a cada llamada, sin pisar los valores que el cliente ya haya puesto.

Existe porque sin él la traza se parte: Spring Cloud OpenFeign no instrumenta el cliente a menos que se agregue `feign-micrometer`, y el resultado es dos trazas separadas donde debería haber una — aunque los logs sí queden correlacionados por `X-CORRELACION-ID`. Resolverlo dentro del starter evita que cada consumer tenga que descubrir esa dependencia por su cuenta.

Se apaga con `plataforma.observability.propagation.feign-enabled: false`.

### Mensajería

Dos métodos, uno en cada extremo:

```java
// al publicar
mensaje.setAttributes(propagator.outboundAttributes());
```

```java
// al consumir
try (ObservabilityScope scope = propagator.openContext(mensaje.getAttributes())) {
  procesar(mensaje);
}
```

`outboundAttributes()` devuelve las cabeceras del catálogo más `traceparent` y `tracestate`. `openContext(...)` hace el camino inverso: escribe las cabeceras al MDC, activa el contexto de OpenTelemetry, y devuelve un alcance que cierra ambos al terminar. Si una cabecera con autogeneración no vino, la acuña — el consumidor de una cola es un punto de entrada legítimo.

### Entrada HTTP

El filtro del starter abre el contexto de las cabeceras del catálogo. El trace context lo extrae la instrumentación de Spring, que ya viene con Actuator.

### `@Async` y hilos propios

```yaml
spring:
  task:
    execution:
      simple:
        context-propagation: true
```

Un hilo nuevo arranca con MDC vacío y sin span activo. Detalle en [Propagación de salida](../funcionalidades/propagacion-salida.md) y [Virtual Threads](../conceptos/virtual-threads.md).

### Sampling

```yaml
management:
  tracing:
    sampling:
      probability: 1.0        # default del starter
    propagation:
      type: w3c               # default del starter
```

El default es capturar todo, con decisión heredada del padre: si el borde decidió muestrear una traza, todos los servicios río abajo la muestrean también. Eso es lo que evita trazas con huecos.

Un servicio de alto volumen puede bajarlo. Al hacerlo conviene tener presente que **la correlación por `X-CORRELACION-ID` no se ve afectada**: los logs siguen agrupables aunque la traza no se haya capturado. Es la razón por la que el ecosistema mantiene las dos cosas.

---

## Correlación entre logs y trazas

No hay que hacer nada. Micrometer Tracing escribe `traceId` y `spanId` en el MDC mientras hay un span activo, así que cualquier `log.info(...)` dentro del tramo sale correlacionado.

Dónde aparece cada cosa:

| Salida | Cómo viaja |
|---|---|
| Consola humana | El patrón muestra la correlación en corchetes; `traceId` y `spanId` están en el MDC pero no se imprimen, para no ensuciar la línea |
| OTLP | El SDK estampa `TraceId` y `SpanId` en el registro, y el appender captura todo el MDC como atributos |
| `gcp-json` | Emite `traceId`, `spanId` y `logging.googleapis.com/trace`, que es lo que hace que Cloud Logging enlace el registro con su traza |

Las dos formas de correlación conviven a propósito:

- **`traceId`** es el identificador técnico de la traza. Lo genera la instrumentación, cambia si el sampling descarta, y sirve para saltar del log a la traza.
- **`X-CORRELACION-ID`** es el identificador de negocio del flujo. Lo acuña el borde, sobrevive al sampling y sirve para que un operador siga una transacción a través de servicios que no comparten backend de trazas.

Detalle en [Correlación y trace context](../funcionalidades/correlacion-y-trace.md).

---

## Spans propios

### Recomendado: la Observation API

Produce **span y métrica de la misma instrumentación**, igual que `@ObservedProcess`. Es lo idiomático en Spring Boot 3 y lo que conviene por defecto para un tramo con nombre propio.

```java
@Component
public class ProcesadorArchivo {

  private final ObservationRegistry observationRegistry;

  public Resultado procesar(Archivo archivo) {
    return Observation.createNotStarted("plataforma.archivo.parseo", observationRegistry)
        .lowCardinalityKeyValue("formato", archivo.formato().name())
        .highCardinalityKeyValue("archivo.nombre", archivo.name())
        .observe(() -> parser.parsear(archivo));
  }
}
```

La distinción entre los dos tipos de key-value **es** la respuesta al problema de cardinalidad:

| Método | Destino | Qué puede llevar |
|---|---|---|
| `lowCardinalityKeyValue` | span **y** métrica | Solo valores de un conjunto acotado: formato, tipo, estado |
| `highCardinalityKeyValue` | **solo** el span | Nombre de archivo, folio, identificador de operación |

`observe(...)` acepta un `Supplier` o un `Runnable`, abre y cierra el alcance, y marca el error si la lambda lanza.

### Un span sin métrica

Cuando solo quieres el tramo en la traza:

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

### Enriquecer el span actual

Sin crear uno nuevo, para agregarle datos al que ya abrió `@ObservedProcess` o el filtro HTTP:

```java
Span actual = tracer.currentSpan();
if (actual != null) {
  actual.tag("registros.procesados", String.valueOf(total));
}
```

El chequeo de nulo importa: sin trazas habilitadas o fuera de un contexto instrumentado, `currentSpan()` devuelve `null`.

---

## Casos borde

### La traza se corta en el salto entre servicios

Revisar en este orden: que el cliente saliente esté instrumentado (con Feign lo está por default, salvo que se haya apagado `feign-enabled`); que el servicio receptor tenga el starter; y que `management.tracing.propagation.type` sea `w3c` a los dos lados.

Si los logs sí están correlacionados por `X-CORRELACION-ID` pero la traza está partida, el problema es específicamente el `traceparent`, no la propagación en general.

### El span propio no aparece

Tres causas habituales: falta el `span.end()` en un `finally`; el span se creó en otro hilo sin propagar el contexto; o la exportación de trazas está apagada.

### El span propio aparece huérfano, sin padre

`tracer.nextSpan()` toma como padre el span activo del hilo actual. Llamado fuera de un contexto instrumentado — por ejemplo en un hilo propio sin decorador de contexto — nace como raíz de una traza nueva.

### Un span por ítem en un lote grande

Un span dentro de un bucle que procesa 10.000 registros genera 10.000 spans para una sola operación: infla la traza, satura el Collector y hace la vista inutilizable. Para lotes, medir el conjunto — un span para el lote, con `registros.procesados` como atributo — y usar contadores para el detalle.

### El `traceId` aparece en el log pero la traza no está en el backend

El sampling la descartó, o el Collector no la recibió. La correlación por `X-CORRELACION-ID` sigue sirviendo para agrupar los logs de ese flujo.

---

## Enlaces

- [Logging con anotaciones](logging-con-anotaciones.md) — la anotación completa.
- [Métricas con anotaciones](metricas-con-anotaciones.md) — dónde no van los identificadores, y por qué.
- [Correlación y trace context](../funcionalidades/correlacion-y-trace.md) — las dos formas de correlación en detalle.
- [Propagación de salida](../funcionalidades/propagacion-salida.md) — Feign, mensajería y `@Async`.
- [Micrometer Observation](../conceptos/micrometer-observation.md) — el modelo detrás de todo esto.
- [OpenTelemetry (OTLP)](../integracion/otlp.md) — el canal hacia el Collector.
