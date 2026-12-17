[← Documentación](../README.md)

# Virtual threads

Este documento explica cómo el MDC del starter `platform-observability-starter` convive con los virtual threads de Java 21, cuál es la regla de oro para no ensuciar hilos reciclados y qué garantías provee el aspect y el filtro HTTP.

## Qué son los virtual threads

Los virtual threads son hilos livianos que la JVM administra sobre un pool pequeño de hilos plataforma (los `carrier threads`). Java 21 los estabiliza como parte de Project Loom. Cada request HTTP puede correr en su propio virtual thread sin costo de creación.

Spring Boot 3.2+ los habilita con una property:

```yaml
spring:
  threads:
    virtual:
      enabled: true
```

Con la property en `true`, el `TomcatProtocolHandler` acepta cada request en un virtual thread, el `TaskExecutor` de `@Async` los usa por default y el `AsyncTaskExecutor` del `WebFluxAutoConfiguration` también.

Un servicio con este starter puede activar virtual threads sin cambios de código. El filtro HTTP, el aspecto y el propagador de mensajería funcionan igual.

## MDC y virtual threads

El MDC de SLF4J está construido sobre `ThreadLocal`. Java 21 mantiene la semántica de `ThreadLocal` en virtual threads: cada virtual thread tiene su propio slot de `ThreadLocal` y el acceso funciona igual que en un hilo plataforma.

Logback lee el MDC via el `MDCAdapter` estándar. No hay adaptador especial para virtual threads. El JSON del log incluye las entradas del MDC del virtual thread activo sin configuración adicional.

En otras palabras: activar `spring.threads.virtual.enabled=true` no cambia nada para el consumer del starter. Los logs emitidos dentro del handler de una request virtual llevan `X-CORRELACION-ID`, `traceId` y el resto de las claves del MDC igual que antes.

## La regla de oro: cerrar el contexto siempre

Los virtual threads se **reciclan**. Cuando termina el trabajo de una request, el virtual thread vuelve al scheduler y queda disponible para otra request. Si el `ThreadLocal` del MDC quedó con entradas colgadas, la próxima request hereda esas entradas y sus logs se atribuyen a una operación distinta.

El mismo problema existe en Tomcat clásico con hilos plataforma —el pool también recicla. La diferencia con virtual threads es de escala: el volumen de reciclado es mucho más alto y una fuga de MDC se manifiesta más rápido.

La regla es simple: **toda escritura al MDC va dentro de un `try-with-resources` que restaura el estado previo al salir**.

## Garantías del starter

El starter cierra el contexto correctamente en las tres puertas de entrada al MDC. El consumer no tiene que hacer nada extra.

- **`FiltroContextoObservabilidadHttp`** — abre el MDC al principio de la cadena de filtros y lo cierra en un `finally` al terminar. El `AlcanceObservabilidad` (`AutoCloseable`) que devuelve `ContextoObservabilidad.abrir(...)` restaura el mapa anterior al cerrarse.
- **`AspectoProcesoObservado`** — cada método `@ObservedProcess` corre dentro de un `try (AlcanceObservabilidad alcance = ContextoObservabilidad.abrir(atributos.contexto()))`. El bloque abarca la ejecución completa del método y la `Observation`. Al salir, el MDC vuelve al estado previo.
- **`PropagadorMensajeriaObservabilidad.abrirContexto(...)`** — devuelve un `AlcanceObservabilidad` para envolver el consumo de un mensaje.

Fragmento real del aspecto (`AspectoProcesoObservado`):

```java
try (AlcanceObservabilidad alcance = ContextoObservabilidad.abrir(atributos.contexto())) {
    Observation observation = Observation.createNotStarted(...)
        .contextualName(proceso.operacion())
        .start();
    try (Scope scope = observation.openScope()) {
        Object resultado = joinPoint.proceed();
        return resultado;
    } finally {
        observation.stop();
    }
}
```

El `AlcanceObservabilidad` es `AutoCloseable` sin excepciones checked. Se puede usar en `try-with-resources` sin manejo especial.

## Warning: escritura manual al MDC

Cuando un consumer escribe al MDC fuera de las tres puertas del starter, es responsable de cerrar el contexto. La API estándar de SLF4J provee `MDC.putCloseable(String, String)` que devuelve un `MDCCloseable`:

Patrón correcto:

```java
try (var ignored = MDC.putCloseable("miClave", valor)) {
    hacerTrabajo();
}
```

Al salir del `try`, `MDCCloseable.close()` remueve la clave del MDC. La clave desaparece pase lo que pase dentro del bloque, incluso con excepción.

Patrón correcto con múltiples claves —usar el helper del starter:

```java
try (var alcance = ContextoObservabilidad.abrir(Map.of(
        "miClave1", valor1,
        "miClave2", valor2))) {
    hacerTrabajo();
}
```

`ContextoObservabilidad.abrir(...)` restaura al cerrar **solo las claves que ese alcance escribió**. Si `miClave1` ya existía, vuelve a su valor previo. Si no existía, se elimina. Las claves que otros componentes agreguen al MDC durante el alcance no se tocan.

## Anti-patrón

Escribir al MDC sin cerrar el contexto es un bug de observabilidad. En un pool de virtual threads, la ejecución siguiente hereda la clave y sus logs se atribuyen a otra operación.

```java
// NO HACER
MDC.put("miClave", valor);
hacerTrabajo();
MDC.remove("miClave");  // no se ejecuta si hacerTrabajo lanza
```

El `MDC.remove` no se ejecuta cuando `hacerTrabajo()` lanza excepción. La clave queda colgada en el virtual thread. Al reciclarse, la próxima request la ve.

Variante igual de mala:

```java
// NO HACER
try {
    MDC.put("miClave", valor);
    hacerTrabajo();
} finally {
    MDC.remove("miClave");  // remueve, pero no restaura el valor previo
}
```

El `remove` elimina la clave, no restaura el valor previo. Si esa clave existía antes con otro valor, el `finally` la borra y la ejecución de más arriba pierde el contexto original.

## Diagrama del ciclo con virtual threads

```mermaid
sequenceDiagram
    participant Sched as Virtual Thread Scheduler
    participant VT as Virtual Thread #42
    participant Filtro as FiltroContextoObservabilidadHttp
    participant App as Handler + @ObservedProcess

    Sched->>VT: asigna a request #1
    VT->>Filtro: doFilter
    Note over Filtro: MDC = {}
    Filtro->>Filtro: abre alcance (MDC = {corr=A})
    Filtro->>App: chain.doFilter
    App->>App: log.info(...) => JSON con corr=A
    App-->>Filtro: return
    Filtro->>Filtro: cierra alcance (MDC = {})
    VT-->>Sched: libera

    Sched->>VT: reasigna a request #2
    VT->>Filtro: doFilter
    Note over Filtro: MDC = {} (limpio)
    Filtro->>Filtro: abre alcance (MDC = {corr=B})
    Filtro->>App: chain.doFilter
    App->>App: log.info(...) => JSON con corr=B
```

Cada request obtiene un MDC vacío porque el `AlcanceObservabilidad` del filtro anterior restauró el estado. El virtual thread reciclado no arrastra `corr=A` a la segunda request.

## Cuándo virtual threads no propagan MDC

Un caso donde el MDC no se propaga automáticamente es cuando el consumer crea un virtual thread nuevo con `Thread.ofVirtual().start(...)`. El nuevo virtual thread arranca con MDC vacío.

```java
// El nuevo virtual thread NO hereda el MDC del hilo padre
Thread.ofVirtual().start(() -> {
    log.info("sin correlacion");  // MDC vacio
});
```

Para propagar el contexto, capturar el MDC antes de arrancar el hilo y abrirlo dentro:

```java
Map<String, String> snapshot = ContextoObservabilidad.actual();
Thread.ofVirtual().start(() -> {
    try (var alcance = ContextoObservabilidad.abrir(snapshot)) {
        log.info("con correlacion");
    }
});
```

Este patrón aplica también a `Executors.newVirtualThreadPerTaskExecutor()`. El executor crea un virtual thread por task y cada task arranca sin MDC.

## Enlaces

- [MDC y correlación](mdc-y-correlacion.md)
- [Propagación de salida](../funcionalidades/propagacion-salida.md)
- [Micrometer Observation](micrometer-observation.md)
