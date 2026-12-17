[← Documentación](../README.md)

# Guía de instrumentación: qué señal usar y cómo

Esta es la página de entrada para instrumentar un servicio. Responde tres preguntas en orden: **qué señal necesito**, **qué debe llevar cada una**, y **cómo se hace con el starter**. Cada sección enlaza a la página que tiene el detalle.

> **Antes de leer: míralo funcionando.** El repo trae un ejemplo ejecutable
> (`ejemplo/`) con dos servicios que se llaman entre sí y una pantalla donde se ven en vivo la
> traza, los logs y las métricas de esa llamada. `cd ejemplo && gradle levantarEjemplo`, y al
> navegador. Diez minutos ahí valen por varias de estas páginas.

## Las tres señales

Observabilidad no es "poner logs". Son tres señales con propósitos distintos, y usar la equivocada es la fuente más común de costo inútil y de diagnósticos imposibles.

| Señal | Responde | Naturaleza | Costo |
|---|---|---|---|
| **Logs** | ¿Qué pasó exactamente en *esta* transacción? | Evento discreto con texto y contexto | Por volumen de eventos |
| **Métricas** | ¿Cuánto, cuántas veces, qué tan rápido, en general? | Serie temporal agregada | Por cantidad de series (cardinalidad) |
| **Trazas** | ¿Por dónde pasó y dónde se fue el tiempo? | Árbol de spans de una transacción | Por volumen de spans |

La regla mental que resuelve el 90% de las dudas:

- Si la pregunta empieza con **"por qué falló este caso"** → log.
- Si empieza con **"cuántos / qué porcentaje / cuánto tarda en promedio"** → métrica.
- Si empieza con **"dónde se demoró / qué llamó a qué"** → traza.

Las tres se conectan por el `traceId` y el `X-CORRELACION-ID`, que el starter pone en todas automáticamente. Desde una métrica que se degrada llegas a las trazas lentas; desde una traza llegas a los logs de ese request exacto.

## Qué debe llevar cada señal

Esta tabla es la parte que más se equivoca:

| | Identificadores (correlación, RUT, folio, nombre de archivo) | Datos de negocio acotados (institución, tipo, estado) | Texto libre |
|---|---|---|---|
| **Log** | Sí, es su lugar natural | Sí | Sí |
| **Métrica** | **Nunca** — cada valor crea una serie temporal | Sí, como tag | No |
| **Traza (span)** | Sí, como atributo | Sí | Como evento del span |

El error caro es meter un identificador como tag de métrica: un tag con 10.000 valores distintos multiplica por 10.000 el almacenamiento de esa métrica y termina con el backend rechazando escrituras. El starter tiene un [guardrail que lo bloquea](../funcionalidades/metricas-y-trazas-custom.md#guardrail-de-cardinalidad), pero conviene entender por qué existe.

El error opuesto también cuesta: intentar responder "cuántos procesos fallaron hoy" contando líneas de log es lento y caro. Para eso está la métrica.

Y algo que va en las tres: **nunca datos personales en claro**. El starter enmascara los campos declarados en `@ObservedField`, las cabeceras del catálogo y los valores envueltos en `ValorSensible.of(...)`. Ver [Masking de PII](../funcionalidades/masking-pii.md).

## Cómo se hace con el starter

### Punto de partida: casi todo ya está instrumentado

Antes de escribir código, revisar qué llega solo:

- Requests HTTP entrantes: métricas (`http.server.requests`), span y correlación en el MDC.
- Llamadas salientes con OpenFeign: span hijo y propagación del contexto.
- JVM, pools, caches: métricas de Actuator.
- Cualquier `log.info(...)` dentro de un request: sale ya correlacionado, sin agregar nada.

### Instrumentar un caso de uso de negocio

Una anotación produce las tres señales a la vez:

```java
@ObservedProcess(
    operacion = "ENVIAR_ARCHIVO",
    idEvento = "ARCHIVO_ENVIADO",
    warnSobreMs = 5000,
    fields = {
        @ObservedField(name = "institucion", expression = "#request.institucion",
                       scope = ObservedFieldScope.METRIC),
        @ObservedField(name = "archivo", expression = "#request.nombreArchivo")
    })
public Resultado enviar(EnvioRequest request) { ... }
```

Eso genera: los logs `observed-process-start/end/error` con duración y campos, el timer `plataforma.observed.process` etiquetado por operación e institución, y el span de la operación. Notar la división: `institucion` (valores acotados) va también a la métrica; `archivo` (un identificador) se queda en el log.

Detalle: [`@ObservedProcess` y `@ObservedField`](../funcionalidades/observed-process.md).

### Escribir un log

SLF4J plano con placeholders. La correlación ya viaja en el MDC — no hay que adjuntarla:

```java
log.info("Archivo {} enviado al destino en {} intentos", nombre, intentos);
```

Cuándo usar cada nivel (INFO para hitos de negocio, WARN para reintentos y degradación, ERROR para lo que exige intervención, DEBUG apagado por defecto): [Niveles de log](../operacion/niveles-de-log.md). Por qué **no** se usa `addKeyValue` para adjuntar contexto: [MDC y correlación](mdc-y-correlacion.md).

### Contar algo propio

Micrometer directo, con el registry que el starter ya dejó configurado:

```java
private final Counter descargados = Counter.builder("plataforma.archivos.descargados")
    .tag("origen", "PROVEEDOR_A")
    .register(registry);
```

Detalle, instrumentos disponibles y las trampas (el gauge con referencia débil, el intervalo de exportación en jobs batch): [Métricas y trazas custom](../funcionalidades/metricas-y-trazas-custom.md).

### Abrir un span propio

Para ver un tramo interno separado dentro de la operación:

```java
Observation.createNotStarted("plataforma.archivo.parseo", observationRegistry)
    .lowCardinalityKeyValue("formato", formato.name())   // va al span Y a la métrica
    .highCardinalityKeyValue("archivo.nombre", nombre)   // va solo al span
    .observe(() -> parser.parsear(archivo));
```

Detalle y la alternativa con `Tracer`: [Métricas y trazas custom](../funcionalidades/metricas-y-trazas-custom.md#trazas-custom).

### Abrir contexto en un proceso sin HTTP

Un job agendado o un trigger no pasa por el filtro HTTP, así que hay que abrir el contexto explícitamente para que sus logs salgan correlacionados:

```java
try (var alcance = iniciador.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
    proceso.ejecutar();
}
```

Y `continuar(correlacionRecibida, idEvento)` cuando el disparador trae correlación de otro sistema. Detalle: [MDC y correlación](mdc-y-correlacion.md#procesos-sin-http-ni-mensajería).

## Errores comunes

- **Adjuntar la correlación a mano en cada log.** Ya está en el MDC; hacerlo convierte una línea en cinco.
- **Un tag de métrica con un identificador.** El guardrail lo remueve y avisa, pero el diseño correcto es no ponerlo.
- **Un span por ítem en un lote de miles.** Medir el lote completo y contar los ítems con un counter.
- **Anotar un método privado con `@ObservedProcess`.** Spring AOP no lo intercepta; el starter avisa al arrancar.
- **Instrumentar a mano lo que ya viene automático** (duración de un request HTTP, llamadas Feign).
- **Confiar en métricas para auditoría de un caso puntual.** Las métricas son agregadas y pueden perder la última ventana si el proceso muere; la evidencia por transacción son los logs.

## Índice de la wiki por tema

**Contexto y correlación**
- [MDC, correlación y trace context](mdc-y-correlacion.md) — cómo se abre el contexto y quién lo hace.
- [Correlación y trace context](../funcionalidades/correlacion-y-trace.md) — `X-CORRELACION-ID`, `traceId`, `spanId`.
- [Cabeceras HTTP y catálogo](../funcionalidades/cabeceras-http.md) — qué cabeceras se leen y propagan.
- [Propagación de salida](../funcionalidades/propagacion-salida.md) — Feign, mensajería, `@Async`.

**Instrumentación**
- [`@ObservedProcess` y `@ObservedField`](../funcionalidades/observed-process.md) — la anotación y todos sus atributos.
- [Métricas y trazas custom](../funcionalidades/metricas-y-trazas-custom.md) — Micrometer directo.
- [Micrometer Observation](micrometer-observation.md) — el modelo detrás de todo.
- [Tag `service.name` en métricas](../funcionalidades/tag-service-name.md) — tags comunes y cardinalidad.

**Logs**
- [Niveles de log](../operacion/niveles-de-log.md) — INFO/WARN/ERROR/DEBUG.
- [Perfiles de Logback](../configuracion/perfiles-logback.md) — qué appender queda activo por ambiente.
- [Logging asíncrono](../funcionalidades/logging-async.md) — por qué el log nunca bloquea al negocio.
- [Masking de PII](../funcionalidades/masking-pii.md) — cómo no filtrar datos personales.

**Salida y operación**
- [OpenTelemetry (OTLP)](../integracion/otlp.md) — cómo salen las tres señales al Collector.
- [Resource attributes](../configuracion/resource-attributes.md) — `service.name`, `service.version`, ambiente.
- [Kubernetes](../integracion/kubernetes.md) — probes y despliegue.
- [Troubleshooting](../operacion/troubleshooting.md) — cuando algo no aparece.
