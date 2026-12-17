[← Documentación](../README.md)

# Propagación de salida

Este documento describe cómo el starter propaga cabeceras del catálogo, trace context y MDC hacia llamadas salientes: HTTP con OpenFeign, mensajería, tareas asíncronas y flujos reactivos.

## Panorama

Tres caminos de propagación coexisten en el starter.

| Canal | Componente |
|---|---|
| HTTP saliente con OpenFeign | `RequestInterceptor` autoregistrado. |
| Mensajería | `PropagadorMensajeriaObservabilidad` + `PropagadorPlataformaTextMap`. |
| `@Async` | Property estándar de Spring Boot. |

OpenFeign es el único cliente HTTP saliente con soporte del starter.

## OpenFeign — `RequestInterceptor`

`PropagacionFeignAutoConfiguration` registra un `RequestInterceptor` bean cuando Feign está en el classpath. El interceptor lee el MDC actual y agrega cada cabecera propagable del catálogo al `RequestTemplate` de cada llamada saliente.

Cabeceras que agrega:

- `X-CORRELACION-ID` con el valor del MDC.
- `X-ID-EVENTO` con el valor del MDC (si está presente).
- Cabeceras adicionales del catálogo con `propagar=true`.

Adicionalmente, Micrometer Tracing agrega `traceparent` y `tracestate` de forma automática cuando `spring-boot-starter-actuator` está activo.

### Ejemplo

```java
@FeignClient(name = "srv-usuarios", url = "${servicios.usuarios.url}")
public interface ClienteUsuarios {

  @GetMapping("/usuarios/{id}")
  Usuario obtener(@PathVariable("id") String id);
}
```

Sin código adicional. Cada llamada a `clienteUsuarios.obtener("42")` sale con las cabeceras del MDC del hilo actual.

### Respeto a cabeceras seteadas por el consumer

El interceptor no sobrescribe cabeceras que el consumer haya seteado manualmente en el `RequestTemplate`. Si el consumer agrega `X-CORRELACION-ID: FOO` a mano, el interceptor no lo cambia:

```java
if (!template.headers().containsKey(nombre)) {
  template.header(nombre, valor);
}
```

Opt-out: `plataforma.observabilidad.propagacion.feign-habilitada: false`.

## `RestClient` y `WebClient` — sin soporte del starter

El starter no registra customizers para `RestClient` ni `WebClient`: OpenFeign es el cliente recomendado del ecosistema. Micrometer Tracing ya inyecta `traceparent` y `tracestate` automáticamente en ambos clientes cuando Actuator está activo, así que el trace context viaja igual. Un servicio que necesite además las cabeceras del catálogo del catálogo en esos clientes agrega un interceptor propio que lea el MDC.

## Mensajería — `PropagadorMensajeriaObservabilidad`

Utilidad para productores y consumidores de mensajes. Encapsula el `TextMapPropagator` compuesto (W3C + catálogo) y las reglas de sanitización y autogeneración del catálogo.

### Producir un mensaje

```java
@Service
public class PublicadorEventos {

  private final PropagadorMensajeriaObservabilidad propagador;
  private final Publisher publisher;

  public void publicar(EventoNotificacionEnviada evento) {
    Map<String, String> atributos = propagador.atributosSalida();
    PubsubMessage mensaje = PubsubMessage.newBuilder()
        .setData(ByteString.copyFromUtf8(evento.toJson()))
        .putAllAttributes(atributos)
        .build();
    publisher.publish(mensaje);
  }
}
```

`atributosSalida()` devuelve un mapa inmutable con:

- Cabeceras propagables del catálogo con los valores del MDC actual.
- Cabeceras W3C `traceparent` y `tracestate` del trace context activo.

El payload del evento va en el cuerpo del mensaje. La metadata de observabilidad va en los atributos.

### Consumir un mensaje

```java
@Component
public class ConsumidorProcesosEventos {

  private final PropagadorMensajeriaObservabilidad propagador;

  public void recibir(PubsubMessage mensaje, AckReplyConsumer ack) {
    try (var alcance = propagador.abrirContexto(mensaje.getAttributesMap())) {
      procesar(mensaje);
      ack.ack();
    }
  }
}
```

`abrirContexto(...)` hace tres cosas:

1. Sanitiza las cabeceras del catálogo presentes en los atributos (un valor inválido se descarta) y autogenera las que tienen `autogenerar-prefijo` configurado y no llegaron — el mismo comportamiento que el filtro HTTP. Un mensaje sin `X-CORRELACION-ID` recibe una correlación nueva; la capa de observabilidad nunca rechaza mensajes.
2. Extrae el trace context W3C y lo activa como current.
3. Escribe las cabeceras al MDC, aplicando la máscara del catálogo cuando la cabecera la define.

El `try-with-resources` garantiza que el MDC y el trace context vuelven al estado previo al terminar.

### `PropagadorPlataformaTextMap`

Implementación `TextMapPropagator` de OpenTelemetry que sabe leer/escribir las cabeceras del catálogo. Se compone con W3C:

```java
TextMapPropagator compuesto = TextMapPropagator.composite(
    W3CTraceContextPropagator.getInstance(),
    new PropagadorPlataformaTextMap(catalogo));
```

`PropagacionMensajeriaAutoConfiguration` construye la composición automáticamente al arrancar. Un consumer que necesita otro propagator (Baggage, B3) compone el suyo y expone `PropagadorMensajeriaObservabilidad` como bean propio.

Opt-out: `plataforma.observabilidad.propagacion.mensajeria-habilitada: false`.

## `@Async` con `ContextPropagatingTaskDecorator`

El executor por defecto de Boot no propaga MDC ni OpenTelemetry Context. Sin configuración, un método `@Async` corre en un hilo con MDC vacío. Los logs pierden `traceId` y `X-CORRELACION-ID`.

Configuración estándar de Boot:

```yaml
spring:
  task:
    execution:
      simple:
        context-propagation: true
```

Con la property en `true`, Boot registra `ContextPropagatingTaskDecorator` en el executor default. El decorator restaura MDC y OpenTelemetry Context en el hilo destino.

Ejemplo:

```java
@Service
public class ReintentadorNotificacion {

  @Async
  public CompletableFuture<Resultado> reintentar(EnviarNotificacionRequest request) {
    return CompletableFuture.completedFuture(caso.ejecutar(request));
  }
}
```

Los logs del método `@Async` heredan el `X-CORRELACION-ID` del request original.

### Executor propio

Para un `ThreadPoolTaskExecutor` custom, agregar el decorator manualmente:

```java
@Bean("executorReintentos")
public ThreadPoolTaskExecutor executorReintentos() {
  ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
  executor.setCorePoolSize(4);
  executor.setMaxPoolSize(8);
  executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
  executor.initialize();
  return executor;
}
```

Sin `setTaskDecorator(...)`, el executor no propaga MDC. La property `spring.task.execution.simple.context-propagation` solo aplica al executor default de Boot.

## Reactor: fuera de alcance

El stack objetivo es bloqueante (servlet + virtual threads + OpenFeign) y el starter no soporta ni documenta pipelines reactivos. Un servicio que excepcionalmente adopte WebFlux configura `spring.reactor.context-propagation=auto` por su cuenta — es el mecanismo estándar de Boot 3.2+, sin participación del starter.

## Casos borde

### `CompletableFuture.supplyAsync(...)` con executor default

El `ForkJoinPool.commonPool()` no propaga MDC. `spring.task.execution.simple.context-propagation` no aplica — esa property es para el executor de Boot, no para el `commonPool` del JDK.

Solución: pasar un executor con `ContextPropagatingTaskDecorator` o abrir el contexto manualmente:

```java
Map<String, String> mdcSnapshot = ContextoObservabilidad.actual();
CompletableFuture.supplyAsync(() -> {
  try (var alcance = ContextoObservabilidad.abrir(mdcSnapshot)) {
    return caso.ejecutar();
  }
});
```

### Kafka consumer

El starter no incluye un consumer Kafka de fábrica. Un consumer que quiere propagar contexto usa `PropagadorMensajeriaObservabilidad.abrirContexto(...)` alrededor del procesamiento del `ConsumerRecord`, pasando las cabeceras del record como mapa:

```java
@KafkaListener(topics = "procesos-eventos")
public void recibir(ConsumerRecord<String, String> record) {
  Map<String, String> atributos = Arrays.stream(record.headers().toArray())
      .collect(Collectors.toMap(Header::key, h -> new String(h.value(), UTF_8)));
  try (var alcance = propagador.abrirContexto(atributos)) {
    procesar(record.value());
  }
}
```

### Ejecutor propio del consumer sin `setTaskDecorator(...)`

El MDC no viaja. Solución: agregar el decorator al bean del executor, o abrir el contexto manualmente en cada tarea.

### Método `@Async` que devuelve `Mono` o `Flux`

`ContextPropagatingTaskDecorator` propaga el MDC al hilo que ejecuta la tarea.

### Feign no propaga la cabecera adicional

Verificar:

1. `propagar: true` en la definición de la cabecera.
2. `plataforma.observabilidad.propagacion.feign-habilitada` no está en `false`.
3. La cabecera está en el MDC al momento de la llamada. Si el consumer perdió el MDC entre el request entrante y la llamada saliente (salto de hilo sin propagación), no hay valor que propagar.

### El `X-CORRELACION-ID` viaja pero el destino no lo ve

Verificar que el filtro HTTP del destino esté activo (`plataforma.observabilidad.http.contexto-habilitado`) y que la ruta no esté en `rutas-excluidas`.

## Enlaces

- [Cabeceras HTTP y catálogo](cabeceras-http.md)
- [Correlación y trace context](correlacion-y-trace.md)
- [MDC y correlación](../conceptos/mdc-y-correlacion.md)
