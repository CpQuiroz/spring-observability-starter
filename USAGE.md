# USAGE — platform-observability-starter

Guía paso a paso para agregar el starter a un servicio nuevo. Empieza desde una aplicación sin observabilidad y termina con logs estructurados, propagación de contexto entre llamadas y métricas por operación.

- **Referencia rápida:** [README.md](README.md).
- **Wiki completa:** [docs/README.md](docs/README.md).

## La aplicación imaginaria

Vamos a instrumentar `srv-notificaciones`, un servicio que envía notificaciones cuando el sistema de procesos emite un evento. La aplicación:

- Expone `POST /notificaciones` para recibir órdenes de envío.
- Guarda cada notificación en PostgreSQL.
- Publica un evento en el topic `notificaciones-enviadas` de Pub/Sub.
- Consume eventos del topic `procesos-eventos` para gatillar notificaciones automáticas.
- Llama a `srv-usuarios` con OpenFeign para resolver el email del destinatario.
- Usa un método `@Async` para reintentar envíos fallidos en background.

## Paso 0 — la aplicación sin observabilidad

Este es el estado inicial del controller:

```java
@RestController
@RequestMapping("/notificaciones")
public class NotificacionesController {

    private final EnviarNotificacion casoDeUso;

    public NotificacionesController(EnviarNotificacion casoDeUso) {
        this.casoDeUso = casoDeUso;
    }

    @PostMapping
    public ResponseEntity<NotificacionEnviada> enviar(@RequestBody EnviarNotificacionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(casoDeUso.ejecutar(request));
    }
}
```

Los logs actuales son planos: `log.info("Enviando notificacion a {}", request.destinatario())`. No hay correlación entre servicios. No hay métricas de duración por operación. Un error en producción obliga a leer archivos de log de varios servicios sin forma de conectar los eventos.

## Paso 1 — agregar la dependencia

Editar `build.gradle`:

```groovy
dependencies {
    implementation 'io.github.cpquiroz:platform-observability-starter:1.0.0-SNAPSHOT'
    implementation 'org.springframework.boot:spring-boot-starter-web'
    implementation 'org.springframework.cloud:spring-cloud-starter-openfeign'
}
```

El starter arrastra Spring AOP, Micrometer Tracing con bridge OpenTelemetry, Micrometer Context Propagation y los exportadores OTLP como `runtimeOnly`. Sin más código, el servicio ya carga la infraestructura de observabilidad.

## Paso 2 — configuración mínima

Agregar en `application.yaml`:

```yaml
spring:
  application:
    name: srv-notificaciones
  task:
    execution:
      simple:
        context-propagation: true

management:
  otlp:
    tracing:
      endpoint: ${OTLP_TRACING_ENDPOINT:http://localhost:4318/v1/traces}
    metrics:
      export:
        url: ${OTLP_METRICS_ENDPOINT:http://localhost:4318/v1/metrics}
    logging:
      endpoint: ${OTLP_LOGS_ENDPOINT:http://localhost:4318/v1/logs}
  opentelemetry:
    resource-attributes:
      service.version: ${SERVICE_VERSION:1.0.0}
```

`spring.task.execution.simple.context-propagation=true` restaura el MDC en el executor de `@Async`. Sin esta property, los logs pierden `traceId` y `X-CORRELACION-ID` al saltar de hilo.

El starter aplica defaults sensatos para el pipeline OTLP: `sampling.probability=1.0` con parent-based (equivale a `parentbased_always_on`), timeouts de 5s y compresión gzip. Un consumer que necesita otros valores los sobreescribe en `management.tracing.*` o `management.otlp.*`.

Los resource attributes viajan con todos los logs, métricas y trazas OTLP: `service.name` sale de `spring.application.name`, `service.version` del mecanismo estándar de Boot (`management.opentelemetry.resource-attributes.*`) y `deployment.environment.name` se deriva automáticamente del primer perfil de Spring activo cuando no se define explícito. Ver `docs/configuracion/resource-attributes.md`.

### Perfiles

Los perfiles de Spring son ambientes, no feature-toggles:

- `local`: laptop del desarrollador. Solo consola humana con color. Sin OTLP.
- Sin `local` (`dev`, `qa`, `prod` — cualquier ambiente desplegado): consola humana + exportación OTLP al Collector configurado.

Para apagar señales no hay perfiles especiales: usar las properties estándar de Boot (`management.otlp.logging.export.enabled=false` y equivalentes para tracing/metrics). Ver `docs/configuracion/perfiles-logback.md`.

## Paso 3 — primer request HTTP

Arrancar el servicio y llamar al endpoint:

```bash
curl -X POST http://localhost:8080/notificaciones \
  -H "Content-Type: application/json" \
  -d '{"destinatario": "usr-42", "asunto": "Bienvenido"}'
```

El filtro `FiltroContextoObservabilidadHttp` actúa antes que el controller. Lee las cabeceras del catálogo desde el request, sanitiza cada una contra su patrón (un valor inválido se descarta; el request nunca se rechaza) y las escribe al MDC. La cabecera `X-CORRELACION-ID` no viene en este request, así que el filtro genera `CORR-<UUID v4>` y la agrega al response.

La respuesta HTTP incluye ahora:

```
HTTP/1.1 201 Created
X-CORRELACION-ID: CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00
```

Cualquier `log.info(...)` que emita el controller o los servicios que llama incluye `X-CORRELACION-ID` en el MDC. Un consumer que vuelva a llamar con el mismo `X-CORRELACION-ID` mantiene la trazabilidad end-to-end.

## Paso 4 — instrumentar el caso de uso

Anotar el método principal del caso de uso con `@ObservedProcess`:

```java
@Service
public class EnviarNotificacion {

    private final RepositorioNotificaciones repositorio;
    private final ClienteUsuarios clienteUsuarios;
    private final PublicadorEventos publicador;

    public EnviarNotificacion(
        RepositorioNotificaciones repositorio,
        ClienteUsuarios clienteUsuarios,
        PublicadorEventos publicador) {
        this.repositorio = repositorio;
        this.clienteUsuarios = clienteUsuarios;
        this.publicador = publicador;
    }

    @ObservedProcess(
        operacion = "ENVIAR_NOTIFICACION",
        idEvento = "NOTIFICACION_ENVIADA",
        warnSobreMs = 2000,
        fields = {
            @ObservedField(name = "destinatario", expression = "#request.destinatario",
                           required = true),
            @ObservedField(name = "asunto", expression = "#request.asunto"),
            @ObservedField(name = "notificacionId", expression = "#result.id")
        })
    public NotificacionEnviada ejecutar(EnviarNotificacionRequest request) {
        Usuario usuario = clienteUsuarios.obtener(request.destinatario());
        Notificacion guardada = repositorio.guardar(Notificacion.desde(request, usuario));
        publicador.publicar(EventoNotificacionEnviada.desde(guardada));
        return NotificacionEnviada.desde(guardada);
    }
}
```

Dos detalles de la anotación:

- `warnSobreMs = 2000`: si el envío tarda más de 2 segundos, el `observed-process-end` sale en `WARN` con el par `thresholdMs=2000` — la señal "latencia sospechosa" sin código en el consumer.
- `expression = "#result.id"`: el campo se resuelve **después** de ejecutar, con el valor de retorno, y aparece solo en `observed-process-end` (nunca en start ni error). Evita el `addKeyValue` a mano para datos que recién se conocen al final.

### Así se ven los logs

El pattern default de la consola humana es:

```
%d{HH:mm:ss.SSS} %-5level [%X{X-CORRELACION-ID:-}] %logger{36} - %msg %kvp%n%throwable
```

Con ese pattern y la configuración mínima del paso 2, el camino feliz produce estas dos líneas en stdout (en `local` con color; aquí en plano):

```
14:32:05.101 INFO  [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - observed-process-start operation="ENVIAR_NOTIFICACION" method="ejecutar" destinatario="usr-42" asunto="Bienvenido"
14:32:05.243 INFO  [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - observed-process-end operation="ENVIAR_NOTIFICACION" method="ejecutar" durationMs="142" destinatario="usr-42" asunto="Bienvenido" notificacionId="ntf-881"
```

El campo `notificacionId` (resuelto de `#result.id`) aparece solo en la línea de fin. Y si el envío supera el umbral de `warnSobreMs`, la línea de fin sale en `WARN`:

```
14:32:07.310 WARN  [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - observed-process-end operation="ENVIAR_NOTIFICACION" method="ejecutar" durationMs="2417" thresholdMs="2000" destinatario="usr-42" asunto="Bienvenido" notificacionId="ntf-881"
```

Y si `ejecutar()` lanza una excepción, el camino de error produce una sola línea `ERROR` cuyo origen apunta al primer frame de código de aplicación (el handler salta los frames de JDK, Spring y AspectJ), seguida del stack completo:

```
14:32:05.118 ERROR [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - observed-process-error operation="ENVIAR_NOTIFICACION" method="ejecutar" durationMs="17" error.type="UsuarioNoEncontrado" errorOriginClass="com.ejemplo.notificaciones.aplicacion.ClienteUsuarios" errorOriginMethod="obtener" errorOriginLine="42" destinatario="usr-99" asunto="Bienvenido"
com.ejemplo.notificaciones.dominio.UsuarioNoEncontrado: el usuario usr-99 no existe
	at com.ejemplo.notificaciones.aplicacion.ClienteUsuarios.obtener(ClienteUsuarios.java:42)
	at com.ejemplo.notificaciones.aplicacion.EnviarNotificacion.ejecutar(EnviarNotificacion.java:31)
	...
```

El aspecto también registra una observación Micrometer llamada `plataforma.observed.process` con tags `operation=ENVIAR_NOTIFICACION` y `outcome=SUCCESS` (o `ERROR`). La observación produce una métrica de duración y una span de OpenTelemetry sin código adicional.

Los campos `destinatario`, `asunto` y `notificacionId` viajan como keyValuePairs en la línea de log, no como entradas separadas del MDC. El MDC solo lleva las cabeceras core: `X-CORRELACION-ID`, `X-ID-EVENTO`, `traceId`, `spanId`.

### Convención: los logs internos no llevan correlación a mano

Todo `log.info(...)` común emitido dentro del request **ya sale correlacionado**: la correlación vive en el MDC (la puso el filtro o el propagador de mensajería) y tanto el pattern de consola como el appender OTLP la agregan solos. Este log:

```java
log.info("Notificación {} guardada para {}", guardada.id(), usuario.id());
```

se ve así, sin ninguna línea extra de contexto:

```
14:32:05.201 INFO  [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - Notificación ntf-881 guardada para usr-42
```

Por lo tanto: **no** usar `log.atInfo().addKeyValue(...)` para correlación ni para contexto que ya declara la anotación — eso duplica lo que el starter hace solo y convierte cada log en cinco líneas indentadas. Incluso el dato que recién se conoce al final del método (el estado, el id generado) se declara en la anotación con una expresión `#result` en vez de emitirse a mano. La API fluida queda para el caso excepcional de un valor intermedio que no está ni en los argumentos ni en el resultado. El resto de los logs internos son SLF4J plano con placeholders.

## Paso 5 — llamar a otro servicio con OpenFeign

Declarar el cliente Feign:

```java
@FeignClient(name = "srv-usuarios", url = "${servicios.usuarios.url}")
public interface ClienteUsuarios {

    @GetMapping("/usuarios/{id}")
    Usuario obtener(@PathVariable("id") String id);
}
```

Cuando `EnviarNotificacion` llama a `clienteUsuarios.obtener("usr-42")`, el `RequestInterceptor` que registró el starter agrega estas cabeceras a la llamada saliente:

- `X-CORRELACION-ID` con el mismo valor que estaba en el MDC.
- `X-ID-EVENTO` si estaba presente.
- Cualquier cabecera adicional del catálogo marcada como `propagar=true`.

Micrometer Tracing agrega también `traceparent` y `tracestate`. El servicio destino recibe el mismo `X-CORRELACION-ID` y conserva la relación en sus propios logs.

El interceptor respeta cabeceras que el consumer haya seteado manualmente en el `RequestTemplate` — no las sobrescribe.

## Paso 6 — publicar un evento a Pub/Sub

Inyectar `PropagadorMensajeriaObservabilidad` en el publicador:

```java
@Service
public class PublicadorEventos {

    private final PropagadorMensajeriaObservabilidad propagador;
    private final Publisher publisher;

    public PublicadorEventos(
        PropagadorMensajeriaObservabilidad propagador, Publisher publisher) {
        this.propagador = propagador;
        this.publisher = publisher;
    }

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

`propagador.atributosSalida()` devuelve un mapa con las cabeceras propagables del catálogo (`X-CORRELACION-ID`, `X-ID-EVENTO` por default) y las cabeceras W3C `traceparent` y `tracestate`. Los datos de negocio del evento viajan en el cuerpo (`evento.toJson()`), no como atributos del mensaje.

## Paso 7 — consumir eventos de Pub/Sub

El consumidor abre y cierra el contexto MDC alrededor del procesamiento:

```java
@Component
public class ConsumidorProcesosEventos {

    private final PropagadorMensajeriaObservabilidad propagador;
    private final NotificarPorEvento casoDeUso;

    public ConsumidorProcesosEventos(
        PropagadorMensajeriaObservabilidad propagador,
        NotificarPorEvento casoDeUso) {
        this.propagador = propagador;
        this.casoDeUso = casoDeUso;
    }

    public void recibir(PubsubMessage mensaje, AckReplyConsumer ack) {
        Map<String, String> atributos = mensaje.getAttributesMap();
        try (var alcance = propagador.abrirContexto(atributos)) {
            EventoProceso evento = EventoProceso.fromJson(mensaje.getData().toStringUtf8());
            casoDeUso.notificar(evento);
            ack.ack();
        }
    }
}
```

`propagador.abrirContexto(atributos)` sanitiza las cabeceras del catálogo presentes en los atributos, extrae el trace context W3C y escribe las cabeceras al MDC. El `try-with-resources` garantiza que el MDC vuelve al estado previo al terminar.

La capa de observabilidad nunca rechaza mensajes: un mensaje sin `X-CORRELACION-ID` recibe una correlación autogenerada, igual que un request HTTP sin ella. Si el negocio exige que un atributo venga en el mensaje, esa validación vive en el adaptador o el caso de uso, no en el starter.

## Paso 8 — métodos `@Async`

El reintento de envío corre en background:

```java
@Service
public class ReintentadorNotificacion {

    private final EnviarNotificacion caso;

    public ReintentadorNotificacion(EnviarNotificacion caso) {
        this.caso = caso;
    }

    @Async
    public CompletableFuture<NotificacionEnviada> reintentar(EnviarNotificacionRequest request) {
        return CompletableFuture.completedFuture(caso.ejecutar(request));
    }
}
```

Con `spring.task.execution.simple.context-propagation=true` del paso 2, el executor por defecto de Boot restaura el MDC en el hilo que ejecuta la tarea. Los logs del `@Async` incluyen el mismo `X-CORRELACION-ID` que el request original.

Para un `ThreadPoolTaskExecutor` propio, agregar el decorador manualmente:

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

`ContextPropagatingTaskDecorator` viene de Spring Boot 3.4+ y restaura MDC y OpenTelemetry Context en el hilo destino.

## Paso 9 — agregar una cabecera propia

`srv-notificaciones` opera para varios tenants y necesita propagar `X-TENANT-ID` entre servicios. Agregarla al catálogo sin tocar código:

```yaml
plataforma:
  observabilidad:
    cabeceras:
      adicionales:
        - nombre: X-TENANT-ID
          propagar: true
          patron: "^[a-z]{2,10}$"
```

Efecto al reiniciar el servicio:

- El filtro HTTP lee `X-TENANT-ID` del request y sanitiza contra el regex.
- Un valor válido llega al MDC y aparece en cada línea de log durante ese request.
- Un valor inválido o ausente simplemente no va al MDC — el request nunca se rechaza. Si el contrato exige la cabecera, esa validación pertenece al gateway (Apigee) o a la aplicación.
- El interceptor Feign agrega `X-TENANT-ID` a cada llamada saliente.
- El publicador de Pub/Sub incluye `X-TENANT-ID` en los atributos del mensaje.
- El consumidor de Pub/Sub la escribe al MDC al abrir el contexto.

## Paso 10 — enmascarar una cabecera sensible

`srv-notificaciones` recibe `X-RUT-CLIENTE` y quiere verla correlacionada en los logs sin exponer el RUT completo. El catálogo soporta una máscara por cabecera:

```yaml
plataforma:
  observabilidad:
    cabeceras:
      adicionales:
        - nombre: X-RUT-CLIENTE
          propagar: false
          patron: "^[0-9]{1,8}-[0-9kK]$"
          mascara:
            activa: true
            patron: "^([0-9]{2}).*(-[0-9kK])$"
            reemplazo: "$1*****$2"
```

El valor llega al MDC ya enmascarado (`12*****-9`) y así aparece en los logs. Una cabecera con máscara activa no puede ser propagable — el valor enmascarado existe solo en el MDC local y jamás viaja. Configurar `mascara.activa: true` junto con `propagar: true` hace fallar el arranque con `IllegalArgumentException`.

## Configuración avanzada

**Reducir volumen de logs.** El log `observed-process-start` puede ruidear en operaciones frecuentes:

```yaml
plataforma.observabilidad.aspecto.log-start-habilitado: false
```

Los logs de fin y error siguen emitiéndose. Cada anotación puede sobrescribir el global en ambas direcciones con el enum `ToggleLog`: `@ObservedProcess(..., logStart = ToggleLog.OFF)` silencia una operación puntual, y `logStart = ToggleLog.ON` conserva el start de una operación crítica aunque el global esté apagado.

**Apagar todo el aspecto.** Para servicios que no usan `@ObservedProcess` o necesitan desactivar la instrumentación AOP completa:

```yaml
plataforma.observabilidad.aspecto.habilitado: false
```

**Formato JSON en stdout en lugar de consola humana.** Usar el structured logging nativo de Spring Boot 3.4+:

```yaml
logging:
  structured:
    format:
      console: ecs
```

Cada log sale como un objeto JSON (formato ECS) con severidad, servicio, mensaje, MDC y los key-value pairs del evento. El appender OTLP sigue activo en paralelo.

**Apagar la exportación OTLP.** Sin perfiles especiales — properties estándar de Boot:

```yaml
management:
  otlp:
    logging:
      export:
        enabled: false
```

Equivalentes para `tracing` y `metrics`.

## Verificación

Chequear que la instrumentación funciona:

1. Arrancar el servicio con `./gradlew bootRun`.
2. Enviar un request sin cabeceras: `curl -v -X POST http://localhost:8080/notificaciones -H "Content-Type: application/json" -d '{"destinatario":"usr-42","asunto":"Test"}'`.
3. Verificar que el response incluye `X-CORRELACION-ID: CORR-<UUID>` en los headers.
4. Buscar en los logs las líneas `observed-process-start` y `observed-process-end` con `operation=ENVIAR_NOTIFICACION`.
5. Confirmar que ambas líneas comparten el mismo `X-CORRELACION-ID` en el MDC.
6. Enviar un request con `X-CORRELACION-ID: CORR-550e8400-e29b-41d4-a716-446655440000` y verificar que el response mantiene el mismo valor.
7. Llamar a `GET /actuator/metrics/plataforma.observed.process` (si actuator expone métricas) y confirmar que hay una entrada con `count > 0`.
8. Si el paso 9 aplica, enviar un request con `X-TENANT-ID` válido y confirmar que aparece en el MDC de los logs y en las cabeceras de la llamada Feign saliente.
9. Si hay un collector OTLP local, verificar que aparecen spans nombradas `ENVIAR_NOTIFICACION` con `outcome=SUCCESS`.

## Próximos pasos

Este tutorial cubre el flujo básico. Para features avanzadas ir a la wiki:

- [Masking de PII](docs/funcionalidades/masking-pii.md) — `@PII`, bundles de RUT/teléfono/email/tarjeta, patrones custom, máscaras por cabecera.
- [Métricas y trazas custom](docs/funcionalidades/metricas-y-trazas-custom.md) — cómo contar archivos, medir tamaños y abrir spans propios sin romper la cardinalidad.
- [Perfiles de Logback](docs/configuracion/perfiles-logback.md) — matriz de ambientes y cómo apagar señales.
- [Resource attributes de OpenTelemetry](docs/configuracion/resource-attributes.md).
- [Kubernetes](docs/integracion/kubernetes.md) — deployment con probes de Actuator, resource limits, graceful shutdown.
- [OpenTelemetry (OTLP)](docs/integracion/otlp.md) — canal canónico de telemetría.
- [Troubleshooting](docs/operacion/troubleshooting.md) — casos comunes.
