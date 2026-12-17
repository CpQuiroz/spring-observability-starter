[← Documentación](../README.md)

# De cero a observabilidad

Esta guía toma una aplicación Spring Boot recién creada y la deja con **logs correlacionados, métricas y trazas** llegando al Collector. Es un recorrido lineal: cada paso dice **qué haces**, **por qué**, y **qué resultado ves**.

El servicio de ejemplo es `srv-cotizaciones`: recibe una cotización por HTTP, la valida y la registra llamando a otro servicio interno. Sirve cualquier servicio; lo que cambia son los nombres.

No hace falta leerla completa antes de empezar. Los pasos 1 a 3 dejan logging útil en menos de diez minutos, y los pasos 4 en adelante suman el resto.

| Paso | Qué consigues |
|---|---|
| [1](#paso-1--agregar-la-dependencia) · [2](#paso-2--identificar-el-servicio-y-el-ambiente) · [3](#paso-3--logging-util-sin-collector) | Logs legibles con formato corporativo, sin infraestructura |
| [4](#paso-4--el-primer-request-http) · [5](#paso-5--instrumentar-el-primer-caso-de-uso) | Correlación end-to-end y la primera operación de negocio instrumentada |
| [6](#paso-6--datos-personales) | Datos personales enmascarados en origen |
| [7](#paso-7--enchufar-el-collector) | Las tres señales viajando por OTLP |
| [8](#paso-8--propagar-hacia-afuera) · [9](#paso-9--kubernetes) | Correlación entre servicios y despliegue |

---

## Paso 0 — el punto de partida

Una aplicación Boot sin nada. Un controlador, un caso de uso, y el logging default de Spring:

```java
@Service
public class RecibirCotizacion {

  private static final Logger log = LoggerFactory.getLogger(RecibirCotizacion.class);

  public CotizacionAceptada ejecutar(CotizacionRequest solicitud) {
    log.info("Recibiendo cotizacion");
    CotizacionAceptada aceptada = registrar(solicitud);
    log.info("Cotizacion aceptada");
    return aceptada;
  }
}
```

Lo que produce:

```
2026-08-18T09:14:22.118-04:00  INFO 21884 --- [srv-cotizaciones] [io-8080-exec-1] c.e.s.RecibirCotizacion : Recibiendo cotizacion
2026-08-18T09:14:22.260-04:00  INFO 21884 --- [srv-cotizaciones] [io-8080-exec-1] c.e.s.RecibirCotizacion : Cotizacion aceptada
```

Qué falta ahí, y es el problema que resuelve el resto de la guía:

- **No hay forma de agrupar esas dos líneas.** Con diez requests concurrentes quedan veinte líneas intercaladas y ninguna pista de cuál va con cuál.
- **No hay duración.** "Cotizacion aceptada" no dice si tardó 8 ms o 8 segundos.
- **La correlación muere en el borde.** Cuando este servicio llame a otro, el segundo no tiene manera de saber que atiende esta misma cotización.
- **No hay métricas ni trazas.** Nadie puede preguntar "cuántas cotizaciones se rechazaron hoy" sin contar líneas de log a mano.
- **Los datos personales salen crudos.** Un `log.info("cliente {}", rut)` deja el RUT en texto plano en el backend.

---

## Paso 1 — agregar la dependencia

### Qué haces

Hay que alinear a mano la versión de OpenTelemetry: el appender de Logback y el exportador OTLP son artefactos separados que solo funcionan juntos si sus versiones se corresponden, y una desalineación se manifiesta como `AbstractMethodError` en runtime, no en compilación.

```groovy
plugins {
  id 'org.springframework.boot' version '3.5.7'
  id 'io.spring.dependency-management' version '1.1.7'
}

ext['opentelemetry.version'] = '1.55.0'

dependencies {
  implementation 'io.github.cpquiroz:platform-observability-starter:1.0.0-SNAPSHOT'
}
```

No hace falta agregar `spring-boot-starter-actuator`: el starter lo declara como `api` porque es lo que aporta el `ObservationRegistry`, el `MeterRegistry` y las probes. Se pone el starter y se acabó.

### Por qué

El starter no es una librería de utilidades que se invoca: es un conjunto de autoconfiguraciones que se activan solas. La única decisión del consumer es agregarlo; a partir de ahí la configuración se hace por properties, no escribiendo código ni XML.

### Qué resultado ves

Sin escribir una línea de YAML, quedan registrados estos beans:

| Autoconfiguración | Qué registra | Se activa si | Cómo se apaga |
|---|---|---|---|
| `HeadersAutoConfiguration` | El catálogo de cabeceras (`X-CORRELACION-ID`, `X-ID-EVENTO` y las que declare el consumer) | siempre | no se apaga |
| `ContextAutoConfiguration` | `Observability`, el punto de entrada para procesos sin HTTP ni mensajería | siempre | no se apaga |
| `OutboundPropagationAutoConfiguration` | `HeaderPropagator`, que entrega las cabeceras propagables a cualquier cliente saliente | siempre | no se apaga |
| `WebAutoConfiguration` | El filtro que abre contexto por request y el enriquecedor de respuestas de error | hay capa web servlet | `plataforma.observability.http.context-enabled: false` y `...error-attributes-enabled: false` |
| `AspectAutoConfiguration` | El aspecto de `@ObservedProcess`, el motor de masking, la política de campos y el validador de arranque | AspectJ en el classpath | `plataforma.observability.aspect.enabled: false` |
| `MessagingPropagationAutoConfiguration` | El propagador compuesto (cabeceras del catálogo + trace context W3C) para mensajería | OpenTelemetry en el classpath | `plataforma.observability.propagation.messaging-enabled: false` |
| `FeignPropagationAutoConfiguration` | El interceptor que inyecta cabeceras y `traceparent` en cada llamada Feign | OpenFeign en el classpath | `plataforma.observability.propagation.feign-enabled: false` |
| `MetricsAutoConfiguration` | El tag global `service.name` y el guardrail de cardinalidad | Actuator en el classpath | `plataforma.observability.metrics.tag-service-name-enabled: false` y `...cardinality.mode: off` |
| `OtlpLogbackAppenderAutoConfiguration` | La conexión entre Logback y el SDK de OpenTelemetry, sin la cual los logs nunca salen por OTLP | hay un `OpenTelemetry` en el contexto | se apaga apagando la exportación OTLP de Boot |
| `ExportMonitoringAutoConfiguration` | La vigilancia del canal hacia el Collector y el endpoint `/actuator/otlp` | el SDK de OpenTelemetry en el classpath | `plataforma.observability.export.enabled: false` |

Las tres primeras no tienen interruptor a propósito: son el contrato de correlación que hace que los servicios del ecosistema se entiendan entre sí. Un servicio que las apagara dejaría de ser rastreable desde afuera.

Al arrancar, la consola ya cambia de aspecto:

```
09:14:22.118 INFO  [] c.e.s.RecibirCotizacion - Recibiendo cotizacion
```

Los corchetes vacíos son el hueco de la correlación: el starter ya reservó el lugar, pero todavía nadie abrió contexto. Se llena en el paso 4.

---

## Paso 2 — identificar el servicio y el ambiente

### Qué haces

```yaml
spring:
  application:
    name: srv-cotizaciones
  profiles:
    active: local        # en el pod: dev, qa o prd
```

### Por qué

Dos properties de Spring, dos consecuencias grandes.

**`spring.application.name`** alimenta el tag `service.name` de todas las métricas y el resource attribute homónimo de OpenTelemetry. Sin él, el valor literal es `unknown` y las métricas del servicio quedan indistinguibles del resto del cluster.

**El perfil activo es el interruptor real de OTLP.** La matriz de Logback tiene dos filas:

| Perfil | Consola | OTLP |
|---|---|---|
| `local` | sí, con color | — |
| cualquier otro (`dev`, `qa`, `prd`) | sí, sin color | **sí** |

Además, el primer perfil activo se convierte en el resource attribute `deployment.environment.name`, que es lo que permite separar dev de producción en el backend sin declarar nada más.

Los perfiles de Spring en este starter son **ambientes**, nunca interruptores de funcionalidad. Para apagar una señal se usan las properties de Boot (`management.otlp.tracing.export.enabled` y compañía), no un perfil.

### Qué resultado ves

En `local`:

```
09:14:22.118 INFO  [] c.e.s.RecibirCotizacion - Recibiendo cotizacion
```

En `qa`, la misma línea sin color, y además el registro sale por OTLP con estos atributos de recurso:

```
service.name = srv-cotizaciones
deployment.environment.name = qa
```

---

## Paso 3 — logging útil sin Collector

### Qué haces

Nada, si tienes Collector. Si todavía no lo tienes y necesitas que los logs se ingesten igual:

```yaml
plataforma:
  observability:
    logging:
      console: gcp-json
```

### Por qué

El canal canónico del starter es OTLP al Collector, y la consola es respaldo forense. Pero un servicio puede necesitar producción antes de que exista el Collector, y ahí no sirve esperar a infraestructura.

En GKE y Cloud Run, el agente del nodo ya recoge stdout. Si lo que sale por stdout es JSON con la forma que Cloud Logging entiende, se ingesta como `jsonPayload` con los campos indexados, sin exportador, sin permisos IAM en el pod y sin acoplar el código a un backend. Cuando el Collector exista, se quita la property, se reinicia, y el canal canónico vuelve a OTLP sin tocar código ni anotaciones.

Valores aceptados: `human` (default), `gcp-json`, `ecs`, `logstash`, `gelf`, o el nombre completo de una clase `StructuredLogFormatter` propia. Un valor no reconocido **cae al formato humano** en vez de abortar el arranque: la property vive en un config server y un error de tipeo no debe tumbar el pod.

### Qué resultado ves

La misma línea, en los dos formatos. Humano:

```
09:14:22.260 INFO  [CORR-3f2a1c88-9d41-4b2e-8a77-15c4e2b90d3f] c.e.s.RecibirCotizacion - Cotizacion aceptada
```

`gcp-json` (una línea por registro, expandida aquí para leerla):

```json
{
  "timestamp": "2026-08-18T13:14:22.260Z",
  "severity": "INFO",
  "message": "Cotizacion aceptada",
  "logger": "com.ejemplo.srv.RecibirCotizacion",
  "correlationId": "CORR-3f2a1c88-9d41-4b2e-8a77-15c4e2b90d3f",
  "eventId": "COTIZACION_ACEPTADA",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "spanId": "00f067aa0ba902b7",
  "logging.googleapis.com/trace": "projects/mi-proyecto/traces/4bf92f3577b34da6a3ce929d0e0e4736"
}
```

Ese `logging.googleapis.com/trace` es lo que hace que Cloud Logging enlace el registro con su traza. Para que aparezca hay que darle el proyecto, por `plataforma.observability.logging.gcp-project-id`, `spring.cloud.gcp.project-id` o la variable de entorno `GOOGLE_CLOUD_PROJECT`.

---

## Paso 4 — el primer request HTTP

### Qué haces

Nada. Con capa web en el classpath, el filtro de contexto ya está registrado y corre antes que el resto de la cadena.

### Por qué

La correlación tiene que nacer en el borde y viajar hacia adentro. El filtro lee las cabeceras del catálogo del request entrante, las sanea y las escribe al MDC durante toda la ejecución. Si la correlación no viene, la acuña.

Un valor que no cumple el patrón declarado **se descarta y se autogenera uno nuevo**. La capa de observabilidad observa: nunca rechaza el request por un valor de telemetría mal formado. Validar contratos es trabajo de la capa de negocio.

Las rutas de infraestructura quedan fuera por default (`/actuator/**`, `/swagger-ui/**`, `/v3/api-docs/**`), configurable con `plataforma.observability.http.excluded-paths`.

### Qué resultado ves

Sin cabecera entrante, el starter acuña la correlación y la devuelve en la respuesta:

```
$ curl -i -X POST localhost:8080/cotizaciones -d '{"rut":"12.345.678-9"}'

HTTP/1.1 200
X-CORRELACION-ID: CORR-3f2a1c88-9d41-4b2e-8a77-15c4e2b90d3f
```

```
09:14:22.118 INFO  [CORR-3f2a1c88-9d41-4b2e-8a77-15c4e2b90d3f] c.e.s.RecibirCotizacion - Recibiendo cotizacion
09:14:22.260 INFO  [CORR-3f2a1c88-9d41-4b2e-8a77-15c4e2b90d3f] c.e.s.RecibirCotizacion - Cotizacion aceptada
```

Las dos líneas del paso 0, ahora agrupables. Con cabecera entrante, el valor recibido se conserva:

```
$ curl -i -X POST localhost:8080/cotizaciones \
    -H 'X-CORRELACION-ID: CORR-7c19b204-33ea-4f81-9d5b-b0e6a1f2c884' -d '{...}'

HTTP/1.1 200
X-CORRELACION-ID: CORR-7c19b204-33ea-4f81-9d5b-b0e6a1f2c884
```

Nada de esto exige tocar el código de negocio: el `log.info("Recibiendo cotizacion")` del paso 0 sale correlacionado sin cambiarlo. Esa es la convención — **la correlación no se pasa a mano por parámetro ni se agrega al mensaje**, vive en el contexto.

---

## Paso 5 — instrumentar el primer caso de uso

### Qué haces

```java
@Service
public class RecibirCotizacion {

  @ObservedProcess(
      operation = "RECIBIR_COTIZACION",
      eventId = "COTIZACION_RECIBIDA",
      warnOverMs = 500,
      fields = {
        @ObservedField(name = "canal",  expression = "#solicitud.canal"),
        @ObservedField(name = "estado", expression = "#result.estado")
      })
  public CotizacionAceptada ejecutar(CotizacionRequest solicitud) {
    return registrar(solicitud);
  }
}
```

Los dos `log.info` del paso 0 se pueden borrar: la anotación los reemplaza y agrega lo que no tenían.

### Por qué

El patrón manual — log de entrada, `try`, medir tiempo, log de salida, `catch`, log de error — es código repetido en cada caso de uso, que cada persona escribe distinto y que nadie recuerda actualizar. La anotación lo emite de forma idéntica en todos los servicios, y de paso produce la métrica y el span de la misma instrumentación.

### Qué resultado ves

Tres cosas de una sola anotación.

**Los logs**, con la duración que antes no estaba:

```
09:14:22.118 INFO  [CORR-3f2a...] c.e.s.RecibirCotizacion - observed-process-start operation="RECIBIR_COTIZACION" method="ejecutar" canal="WEB"
09:14:22.260 INFO  [CORR-3f2a...] c.e.s.RecibirCotizacion - observed-process-end operation="RECIBIR_COTIZACION" method="ejecutar" durationMs=142 canal="WEB" estado="ACEPTADA"
```

Si la operación supera los 500 ms declarados, el fin sube solo a WARN:

```
09:14:23.030 WARN  [CORR-3f2a...] c.e.s.RecibirCotizacion - observed-process-end operation="RECIBIR_COTIZACION" method="ejecutar" durationMs=812 thresholdMs=500 canal="WEB" estado="ACEPTADA"
```

Y si lanza, el error apunta a la línea real de negocio, no al proxy de Spring:

```
09:14:22.301 ERROR [CORR-3f2a...] c.e.s.RecibirCotizacion - observed-process-error operation="RECIBIR_COTIZACION" method="ejecutar" durationMs=183 error.type="ProcesoRechazadoException" errorOriginClass="com.ejemplo.srv.RecibirCotizacion" errorOriginMethod="registrar" errorOriginLine=64 canal="WEB"
com.ejemplo.srv.ProcesoRechazadoException: folio duplicado
    at com.ejemplo.srv.RecibirCotizacion.registrar(RecibirCotizacion.java:64)
    ...
```

**La métrica**, un timer con las dimensiones ya puestas:

```
plataforma.observed.process{operation="RECIBIR_COTIZACION", outcome="SUCCESS", service.name="srv-cotizaciones"}
```

**El span**, llamado `recibir_cotizacion`, con los mismos tags y el error marcado si lo hubo.

El detalle completo de la anotación está en las tres guías por señal: [logging](logging-con-anotaciones.md), [métricas](metricas-con-anotaciones.md) y [trazas](trazas-con-anotaciones.md).

---

## Paso 6 — datos personales

### Qué haces

Activar los presets que apliquen al servicio:

```yaml
plataforma:
  observability:
    aspect:
      masking:
        presets:
          rut: true
          email: true
```

Y marcar lo sensible en el modelo:

```java
public record CotizacionRequest(String canal, @PII String rut, String folio) {}
```

O directamente en el parámetro, cuando el DTO viene de otro módulo y no se puede tocar:

```java
@ObservedProcess(
    operation = "RECIBIR_COTIZACION",
    fields = @ObservedField(name = "rut", expression = "#solicitud.rut"))
public CotizacionAceptada ejecutar(@PII CotizacionRequest solicitud) { ... }
```

### Por qué

Enmascarar en origen y no confiar en un filtro de salida. El Collector puede tener un procesador de redacción, pero eso protege lo que sale por OTLP y no lo que quedó en stdout ni lo que ya se escribió a disco. Un dato que nunca se formó en texto plano no se filtra.

Los presets vienen apagados por default: el masking cuesta un paso de expresión regular por valor y no todos los servicios manejan datos personales. Si el aspecto detecta que hay `@ObservedProcess` sin ningún masking configurado, avisa al arrancar.

### Qué resultado ves

Sin masking:

```
observed-process-end operation="RECIBIR_COTIZACION" durationMs=142 rut="12.345.678-9"
```

Con el preset activo o con `@PII`:

```
observed-process-end operation="RECIBIR_COTIZACION" durationMs=142 rut="*****"
```

El preset reemplaza **solo el tramo que coincide**, así que un mensaje mixto conserva su contexto: `"Proceso 12.345.678-9 finalizado"` sale como `"Proceso ***** finalizado"`.

Detalle de las cuatro capas de masking en [Masking de PII](../funcionalidades/masking-pii.md).

---

## Paso 7 — enchufar el Collector

### Qué haces

```yaml
management:
  otlp:
    tracing:
      endpoint: http://otel-collector:4318/v1/traces
    metrics:
      export:
        url: http://otel-collector:4318/v1/metrics
        step: 60s
    logging:
      endpoint: http://otel-collector:4318/v1/logs
      export:
        enabled: true
```

### Por qué

El starter termina en OTLP. El Collector es responsabilidad de infraestructura y es quien lleva la telemetría a Cloud Logging, Monitoring y Trace. La aplicación **no necesita permisos IAM** de esos servicios: esa identidad vive en el Collector.

`management.otlp.logging.export.enabled: true` merece atención aparte: sin ese flag Boot no construye el proveedor de logs de OpenTelemetry, el appender queda conectado a nada y los registros no salen — aunque los endpoints estén bien puestos y las trazas y métricas sí funcionen.

Lo demás ya tiene defaults seguros puestos por el starter, con la precedencia más baja posible, así que cualquier valor del consumer gana:

| Property | Valor |
|---|---|
| `management.tracing.sampling.probability` | `1.0` |
| `management.tracing.propagation.type` | `w3c` |
| `management.otlp.tracing.timeout` | `5s` |
| `management.otlp.tracing.compression` | `gzip` |
| `management.otlp.metrics.export.timeout` | `5s` |
| `management.otlp.logging.timeout` | `5s` |
| `management.otlp.logging.compression` | `gzip` |

### Qué resultado ves

Las tres señales, correlacionadas entre sí:

- **Cloud Logging** — cada registro con `traceId`, `spanId`, la correlación y los campos de `@ObservedField` como atributos indexados, no dentro del texto.
- **Cloud Monitoring** — `plataforma.observed.process` con sus dimensiones, más `http.server.requests`, las métricas de JVM y las de pools que aporta Actuator.
- **Cloud Trace** — el span `recibir_cotizacion` dentro del span del request HTTP.

---

## Paso 8 — propagar hacia afuera

### Qué haces

Para **OpenFeign**, nada: el interceptor ya está registrado y agrega las cabeceras propagables del catálogo más el `traceparent` W3C a cada llamada.

Para **mensajería**, inyectar `MessagingPropagator` y usar sus dos métodos:

```java
// al publicar
mensaje.setAttributes(propagator.outboundAttributes());

// al consumir
try (ObservabilityScope scope = propagator.openContext(mensaje.getAttributes())) {
  procesar(mensaje);
}
```

Para **procesos sin HTTP ni mensajería** — un `@Scheduled`, un `CommandLineRunner`, un trigger de Cloud Scheduler:

```java
try (ObservabilityScope scope = observability.openNew("CONCILIACION_DIARIA")) {
  conciliar();
}
```

Para **`@Async`**:

```yaml
spring:
  task:
    execution:
      simple:
        context-propagation: true
```

### Por qué

Cada uno de esos es un punto donde el contexto se pierde si nadie lo transporta: un hilo nuevo arranca con MDC vacío, y un mensaje o una llamada HTTP no llevan nada que el receptor pueda leer. `openNew` acuña una correlación nueva; `continueFrom` continúa una recibida, y si el valor recibido no es válido la descarta y acuña una nueva en vez de fallar.

### Qué resultado ves

La misma correlación y la misma traza cruzando el salto:

```
# srv-cotizaciones
09:14:22.118 INFO  [CORR-3f2a...] c.e.s.RecibirCotizacion - observed-process-start operation="RECIBIR_COTIZACION"

# srv-procesos, otro pod
09:14:22.204 INFO  [CORR-3f2a...] c.a.p.RegistrarProceso - observed-process-start operation="REGISTRAR_PROCESO"
```

Y en Cloud Trace, un solo `traceId` con los spans de los dos servicios anidados.

---

## Paso 9 — Kubernetes

### Qué haces

```yaml
management:
  server:
    port: 8081
  endpoint:
    health:
      probes:
        enabled: true
  endpoints:
    web:
      exposure:
        include: health, info, metrics, loggers
```

Y en el manifiesto, apuntar las probes a los endpoints nativos de Actuator:

```yaml
livenessProbe:
  httpGet: { path: /actuator/health/liveness, port: 8081 }
readinessProbe:
  httpGet: { path: /actuator/health/readiness, port: 8081 }
```

### Por qué

Las probes `liveness` y `readiness` **ya están activas**: el starter enciende `management.endpoint.health.probes.enabled` con la precedencia más baja, porque Boot solo las activa cuando detecta Kubernetes y eso hace que local y CI no se parezcan al pod. Lo que sí declara el consumer es el puerto y la lista de exposición.

El puerto de management separado deja las probes y las métricas fuera del tráfico de negocio: no pasan por el filtro de contexto, no se exponen al ingress y no ensucian `http.server.requests`.

`loggers` no viene en la lista por default y hay que agregarlo a propósito: es un endpoint de **escritura** — un `POST /actuator/loggers/{paquete}` cambia el nivel en caliente — y en el puerto de negocio queda al alcance de cualquiera que llegue a la aplicación. Con el puerto de management separado, habilita el diagnóstico sin reiniciar el pod. Es la herramienta de diagnóstico en producción; el protocolo de uso está en [Debug dinámico](../operacion/debug-dinamico.md).

### Qué resultado ves

Probes que responden con el estado real de la aplicación, y un servicio diagnosticable sin redespliegue.

---

## Qué pasa si el Collector se cae

La pregunta que decide si esto se puede desplegar. La respuesta: **el negocio no se entera**.

- El contexto de la aplicación **arranca** aunque el endpoint OTLP apunte a un puerto donde nadie escucha.
- Los logs siguen apareciendo en consola, porque la consola es un appender independiente del pipeline OTLP.
- Un método `@ObservedProcess` completo se ejecuta sin lanzar: logs, métrica y span.
- El hilo de negocio **no bloquea**: los procesadores por lotes del SDK corren en hilos propios y el productor solo encola. Si la cola se satura, el SDK **descarta en silencio** en vez de aplicar contrapresión sobre quien escribe el log.

Esto está verificado, no supuesto: `OtlpSafetyWithoutCollectorTest` levanta la aplicación contra un puerto muerto y afirma que el contexto arranca, que cincuenta registros consecutivos tardan menos de cinco segundos y que la operación instrumentada completa sin excepción.

El precio de ese diseño es explícito: **la telemetría es descartable, el procesamiento de negocio no**. Si el Collector estuvo caído, esa ventana de telemetría se perdió. La consola queda como respaldo forense.

### Y cómo te enteras de que se cayó

Ese mismo diseño tiene una consecuencia incómoda: si el descarte es silencioso, la caída es invisible desde adentro. El starter la hace visible sin cambiar el comportamiento.

**Un WARN por consola**, solo cuando el canal cambia de estado — no por lote fallido, que llenaría stdout justo cuando alguien necesita leerlo:

```
WARN [plataforma-observability] El Collector no acepta TRACES tras 3 envios seguidos fallidos. La
telemetria de esta ventana se pierde; el procesamiento de negocio no se ve afectado y la consola
sigue funcionando. Diagnostico en /actuator/otlp.
```

Sale por el appender de consola, que es independiente del pipeline OTLP: por eso sobrevive a la caída que está reportando.

**Un endpoint para preguntar**, `GET /actuator/otlp`. Hay que agregarlo a la lista de exposición como cualquier endpoint distinto de `health`.

```json
{
  "estado": "REACHABLE",
  "fuente": "exports",
  "endpoint": "http://otel-collector:4318/v1/traces",
  "traces": { "estado": "REACHABLE", "ultimoExitoso": "2026-08-18T19:40:12Z", "fallosSeguidos": 0 },
  "logs":   { "estado": "REACHABLE", "ultimoExitoso": "2026-08-18T19:40:10Z", "fallosSeguidos": 0 },
  "metricas": "no observada: la exporta micrometer-registry-otlp, que no pasa por el SDK de OpenTelemetry"
}
```

**Un evento para enganchar un aviso externo**, si quieres que una caída dispare algo:

```java
@Async
@EventListener
public void avisar(OtlpExportStateChangedEvent evento) {
  if (evento.current() == OtlpExportState.UNREACHABLE) {
    alertas.enviar("Collector inalcanzable: " + evento.signal());
  }
}
```

Detalle, límites y las tres advertencias que conviene leer antes de enganchar una alerta: [Saber si el Collector responde](../integracion/otlp.md#saber-si-el-collector-responde).

---

## Verificación

Con el servicio arriba, en orden:

1. **La aplicación arranca sin WARN del starter.** Un `[plataforma-observability]` en el log de arranque señala que falta el `ObservationRegistry` o que hay `@ObservedProcess` sin masking configurado.
2. **`curl -i localhost:8080/tu-endpoint`** devuelve la cabecera `X-CORRELACION-ID` con formato `CORR-<uuid>`.
3. **La misma correlación aparece en los corchetes** de todas las líneas de log de ese request.
4. **Mandar una correlación propia** con `-H 'X-CORRELACION-ID: CORR-...'` y verificar que se conserva en vez de regenerarse.
5. **`observed-process-start` y `observed-process-end`** aparecen para el método anotado, con `durationMs` en el fin.
6. **Provocar un error** y verificar que `observed-process-error` trae `error.type` y que `errorOriginLine` apunta a la línea real del código de negocio.
7. **`curl localhost:8081/actuator/metrics/plataforma.observed.process`** devuelve el timer con los tags `operation`, `outcome` y `service.name`.
8. **Un campo con dato personal** sale como `*****` en el log, no en texto plano.
9. **Si hay Collector**: la traza aparece en el backend con el span de la operación anidado dentro del span del request.
10. **Si hay un segundo servicio**: el `traceId` es el mismo a los dos lados del salto, y la correlación también.

---

## El mínimo y el completo

**Mínimo viable** — logs correlacionados, sin infraestructura:

```yaml
spring:
  application:
    name: srv-cotizaciones
  profiles:
    active: local
```

**Completo** — las tres señales al Collector, en un ambiente desplegado:

```yaml
spring:
  application:
    name: srv-cotizaciones
  profiles:
    active: qa
  task:
    execution:
      simple:
        context-propagation: true

management:
  server:
    port: 8081
  endpoint:
    health:
      probes:
        enabled: true
  endpoints:
    web:
      exposure:
        include: health, info, metrics, loggers
  otlp:
    tracing:
      endpoint: http://otel-collector:4318/v1/traces
    metrics:
      export:
        url: http://otel-collector:4318/v1/metrics
        step: 60s
    logging:
      endpoint: http://otel-collector:4318/v1/logs
      export:
        enabled: true
  opentelemetry:
    resource-attributes:
      service.version: ${BUILD_VERSION:desconocida}

plataforma:
  observability:
    aspect:
      masking:
        presets:
          rut: true
          email: true
```

---

## Siguientes pasos

- [Logging con anotaciones](logging-con-anotaciones.md) — los tres eventos, los toggles, los campos, los mensajes de negocio y el masking.
- [Métricas con anotaciones](metricas-con-anotaciones.md) — qué llega gratis, cómo agregar dimensiones y contadores propios sin romper la cardinalidad.
- [Trazas con anotaciones](trazas-con-anotaciones.md) — spans, propagación entre servicios y correlación con los logs.
- [Ejemplo ejecutable](https://github.com/CpQuiroz/spring-observability-starter/blob/main/ejemplo/README.md) — dos servicios y un visor donde todo esto se ve en vivo.
- [Properties](../configuracion/properties.md) — la referencia completa de `plataforma.observability.*`.
- [Troubleshooting](../operacion/troubleshooting.md) — cuando algo de lo anterior no pasa.
