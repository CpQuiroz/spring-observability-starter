[← Documentación](../README.md)

# Troubleshooting

Esta guía cubre los síntomas más comunes en un servicio con `platform-observability-starter`. Cada caso lista síntoma, causa raíz, solución y snippet cuando aplica.

## Contexto y MDC

### Un método `@Async` no propaga el MDC

**Síntoma.** Un método anotado con `@Async` emite logs sin `X-CORRELACION-ID` ni `traceId`.

**Causa raíz.** El executor por defecto de Spring Boot ejecuta la tarea en un hilo distinto al del caller. Ese hilo empieza con el MDC vacío.

**Solución para el executor default.** Agregar la property:

```yaml
spring:
  task:
    execution:
      simple:
        context-propagation: true
```

**Solución para un `ThreadPoolTaskExecutor` propio.** Agregar un `TaskDecorator` que propague el contexto:

```java
@Bean
public ThreadPoolTaskExecutor executor() {
    var executor = new ThreadPoolTaskExecutor();
    executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
    executor.initialize();
    return executor;
}
```

## Filtros HTTP

### El valor enviado no aparece en el MDC y el response trae otro `X-CORRELACION-ID`

**Síntoma.** El request incluye `X-CORRELACION-ID: abc-123` pero los logs muestran un valor `CORR-<UUID>` distinto y el response devuelve ese valor nuevo.

**Causa raíz.** El valor no cumple el patrón regex configurado para la cabecera. El filtro sanitiza: descarta el valor inválido como si no hubiera llegado y, como la correlación tiene autogeneración, genera uno nuevo. El starter jamás responde 400 por cabeceras — la validación de contrato pertenece al gateway o a la aplicación.

**Solución.** Revisar el patrón de la cabecera. Para `X-CORRELACION-ID` el default exige `CORR-<UUID v4>`:

```yaml
plataforma:
  observabilidad:
    cabeceras:
      correlacion:
        patron: "(?i)^CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
```

Ajustar el patrón o mandar un valor que cumpla el default.

### La cabecera adicional no se propaga a Feign

**Síntoma.** El servicio declara `X-TENANT-ID` en `adicionales`. El request llega con esa cabecera. Al llamar a otro servicio con OpenFeign, `X-TENANT-ID` no viaja en el request saliente.

**Causa raíz.** La definición tiene `propagar: false`. El default para cabeceras adicionales es `true`, pero un typo o override lo puede haber apagado.

**Solución.** Verificar la definición:

```yaml
plataforma:
  observabilidad:
    cabeceras:
      adicionales:
        - nombre: X-TENANT-ID
          propagar: true
```

Verificar también que el interceptor se registró. Buscar en los logs de arranque `RequestInterceptor` o el bean `InterceptorPropagacionCabeceras`. Si no aparece, revisar `plataforma.observabilidad.propagacion.feign-habilitada` (default `true`).

## Mensajería

### Un mensaje consumido loguea con una correlación que el productor no envió

**Síntoma.** Los logs del consumidor muestran un `X-CORRELACION-ID` nuevo (`CORR-<UUID>`) que no coincide con el flujo del productor.

**Causa raíz.** El mensaje llegó sin `X-CORRELACION-ID` (o con un valor que no cumple el patrón). `abrirContexto(...)` autogenera la correlación, igual que el filtro HTTP — la capa de observabilidad nunca rechaza mensajes, pero el rastro con el productor se corta.

**Solución.** Ajustar el productor para que adjunte los atributos de salida:

```java
Map<String, String> atributos = propagadorMensajeria.atributosSalida();
mensaje.putAllAttributes(atributos);
```

Con eso el mensaje viaja con la correlación del contexto del productor y el consumidor la hereda.

## Aspecto `@ObservedProcess`

### El aspecto no dispara

**Síntoma.** Un método anotado con `@ObservedProcess` no emite `observed-process-start` ni `observed-process-end`.

**Causa raíz.** Alguna de estas tres condiciones no se cumple:

1. La clase que contiene el método no es un bean de Spring.
2. El método no es `public`.
3. La llamada al método viene del mismo `this`, no de otro bean. Spring AOP solo intercepta llamadas que pasan por el proxy.

**Solución.** Verificar las tres condiciones. Anotar la clase con `@Service` o `@Component`. Cambiar la visibilidad a `public`. Para la self-invocation, extraer el método a un colaborador público (otro bean) o usar self-injection.

El starter ayuda con las condiciones estáticas: `ValidadorProcesosObservados` detecta al arrancar anotaciones sobre métodos `private`, `static` o `final` y emite un WARN (o aborta el arranque con `plataforma.observabilidad.aspecto.validar-interceptables: fail`). La self-invocation no es detectable estáticamente — buscar en los logs de arranque el WARN antes de revisar el call-site.

Ejemplo de llamada interna que no dispara:

```java
@Service
public class Servicio {
    @ObservedProcess(operacion = "OP") // no dispara
    public void metodoObservado() { /* ... */ }

    public void otroMetodo() {
        metodoObservado(); // this.metodoObservado(): no pasa por el proxy
    }
}
```

Si el problema persiste, revisar que `spring-boot-starter-aop` esté en el classpath.

### Los logs `observed-process-*` aparecen bajo el logger del starter

**Síntoma.** El log `observed-process-end` aparece con `logger=io.github.cpquiroz.observability.aop.HandlerLogsProcesoObservado` en vez del logger de la clase de negocio.

**Causa raíz.** El `HandlerLogsProcesoObservado` usa `LoggerFactory.getLogger(ctx.claseInterceptada())` para emitir cada evento. Si el log aparece bajo el paquete del starter, algo reemplazó el handler o la clase interceptada no llegó al contexto.

**Solución.** Verificar que no exista un bean `ObservationHandler<ContextoProcesoObservado>` propio que reemplace el default sin conservar el patrón de logger. Si el handler custom es necesario, obtener el logger de `ctx.claseInterceptada()` en vez de un logger propio.

### WARN "No hay ObservationRegistry" al arrancar

**Síntoma.** Al arrancar, aparece la línea:

```
[plataforma-observability] No hay ObservationRegistry en el contexto. El aspecto
@ObservedProcess emite logs pero NO produce metricas ni spans OpenTelemetry.
```

**Causa raíz.** `spring-boot-starter-actuator` no está en el classpath, o el consumer no expone un `ObservationRegistry` como bean. El aspecto usa `ObservationRegistry.NOOP` como fallback y sigue funcionando parcialmente.

**Solución.** Agregar Actuator al `build.gradle`:

```groovy
implementation 'org.springframework.boot:spring-boot-starter-actuator'
```

Alternativa: exponer un `ObservationRegistry` propio como `@Bean`.

### WARN "@ObservedProcess sin masking configurado" al arrancar

**Síntoma.** El starter detecta al menos un `@ObservedProcess` en la aplicación pero no hay bundles de masking activos ni patrones adicionales.

**Causa raíz.** Los `@ObservedField` van a llegar crudos al log. Un campo con RUT, correo o número de tarjeta va a Cloud Logging sin enmascarar.

**Solución.** Dos formas de resolver:

1. Activar el bundle correspondiente:

```yaml
plataforma:
  observabilidad:
    aspecto:
      mascara:
        bundles:
          rut-chileno: true
```

2. Anotar los campos personales con `@PII` (o cualquier anotación llamada `PII`).

## Response de error

### El 500 sale sin `traceId` ni `X-CORRELACION-ID` en el body

**Síntoma.** Una excepción no manejada devuelve un `500` con el JSON estándar de Spring Boot pero sin los campos de observabilidad.

**Causa raíz.** El `ObservabilidadErrorAttributesCustomizer` no está activo. Alguna de estas:

1. La property `plataforma.observabilidad.http.error-attributes-habilitado` está en `false`.
2. Un bean `ErrorAttributes` custom en el consumer reemplazó el customizer del starter.

**Solución.** Verificar la property (default `true`):

```yaml
plataforma:
  observabilidad:
    http:
      error-attributes-habilitado: true
```

Si el consumer tiene su propio `@ControllerAdvice` con `ProblemDetail`, la metadata se agrega dentro del `ErrorAttributes` que ese advice consume. Si el consumer necesita otro `ErrorAttributes`, basta con declararlo como bean: el del starter usa `@ConditionalOnMissingBean` y cede sin conflicto. Para conservar `traceId` y cabeceras, extender `ObservabilidadErrorAttributesCustomizer`.

## Async y alta carga

### Los logs se dejan de emitir bajo alta carga

**Síntoma.** Bajo picos de tráfico, el hilo del request queda bloqueado en `log.info(...)`. Después de unos segundos, algunos eventos no aparecen en Cloud Logging.

**Causa raíz.** El `AsyncAppender` de la consola humana tiene `queueSize=8192` y `neverBlock=false`. Si la queue se satura, bloquea al productor hasta drenar. Si el productor abandona antes (timeout de request, muerte del pod), pierde el evento. El canal OTLP no participa en este bloqueo: su queue vive en el `BatchLogRecordProcessor` del SDK, que bajo saturación descarta silenciosamente en vez de bloquear.

**Solución.** Sobreescribir el `logback-spring.xml` del consumer con parámetros más tolerantes. Para nunca bloquear a cambio de perder eventos:

```xml
<appender name="PLATAFORMA_CONSOLE_HUMANA" class="ch.qos.logback.classic.AsyncAppender">
    <queueSize>32768</queueSize>
    <neverBlock>true</neverBlock>
    <appender-ref ref="PLATAFORMA_CONSOLE_HUMANA_SYNC"/>
</appender>
```

Trade-off: `neverBlock=true` descarta eventos silenciosamente cuando la queue se llena. `queueSize` más alta consume más memoria.

### `AsyncAppender` no drena logs en SIGTERM

**Síntoma.** Cuando Kubernetes envía `SIGTERM` al pod, los últimos logs no llegan a Cloud Logging.

**Causa raíz.** El shutdown hook de la JVM se ejecuta antes de que el `AsyncAppender` de la consola humana drene la queue. Los eventos pendientes se pierden. Los logs OTLP pendientes drenan por su lado en el shutdown del SDK (`BatchLogRecordProcessor`).

**Solución.** Configurar un `shutdownHook` explícito en Logback:

```xml
<configuration>
    <shutdownHook class="ch.qos.logback.core.hook.DefaultShutdownHook">
        <delay>3000</delay>
    </shutdownHook>
    <!-- resto de la configuracion -->
</configuration>
```

El delay de 3 segundos da tiempo a drenar la queue antes de cortar. Ajustar según el `terminationGracePeriodSeconds` del pod (default 30 s).

## Pipeline OTLP

### Logs duplicados en el backend

**Síntoma.** Cada línea aparece dos veces en el backend de logs (por ejemplo Cloud Logging).

**Causa raíz.** El mismo log viaja por dos rutas:

1. El appender OTLP lo exporta al Collector, que lo reenvía al backend.
2. El agente de nodo (fluentbit u Ops Agent) rasca `stdout` (la consola humana) y lo publica al mismo backend.

**Solución.** Un solo destino final de logs por ambiente. Coordinar con infra un exclusion filter que descarte uno de los dos streams, o apagar la señal de logs OTLP con `management.otlp.logging.export.enabled=false` y dejar la ingesta a cargo del agente.

### Los logs no llegan al Collector pero métricas y trazas sí

**Síntoma.** El Collector recibe métricas y trazas de la aplicación, pero cero logs. La configuración de `management.otlp.logging.*` parece correcta.

**Causa raíz.** El `OpenTelemetryAppender` de Logback queda registrado pero dormido si nadie invoca `OpenTelemetryAppender.install(openTelemetry)`. El starter lo instala desde `OtlpLogbackAppenderAutoConfiguration` al arrancar el contexto, así que el caso normal está cubierto.

Si el síntoma aparece igual, verificar en orden:

1. `management.otlp.logging.export.enabled=true` y el endpoint de logs configurado — sin exportación habilitada, el `SdkLoggerProvider` no se construye y el appender queda dormido aunque esté instalado.
2. Que el `logback-spring.xml` efectivo incluya el appender `PLATAFORMA_OTLP` en el root (un `logback-spring.xml` propio del consumer puede haberlo omitido). El appender debe colgar **directamente** del root — envuelto en un `AsyncAppender` queda invisible para `install()`.
3. Versiones alineadas de OpenTelemetry — ver el caso siguiente.

El test `CollectorE2eTest` del starter (auto-skippable sin Podman) reproduce el flujo completo contra un Collector real y sirve como verificación de referencia.

### `AbstractMethodError` o `NoSuchMethodError` al emitir un log

**Síntoma.** Al primer log de error (o al primer log, según el caso) aparece en consola algo como:

```
Handler observability fallo emitiendo stop: java.lang.AbstractMethodError:
Receiver class io.opentelemetry.sdk.logs.ExtendedSdkLogRecordBuilder does not define
or inherit an implementation of the resolved method 'setException(java.lang.Throwable)'
of interface io.opentelemetry.api.incubator.logs.ExtendedLogRecordBuilder
```

La aplicación sigue funcionando —el handler aísla sus fallos del método de negocio— pero ese log no llega a OTLP.

**Causa raíz.** Versiones desalineadas de OpenTelemetry. El appender de logs es un artefacto de instrumentación (`io.opentelemetry.instrumentation`) atado a una versión concreta del API, y arrastra el `api-incubator` en su línea alpha. El BOM de Spring Boot gestiona el `api` y el `sdk` pero **no** el incubator, así que sin el override conviven un incubator nuevo con un sdk más antiguo: el incubator declara métodos que el sdk no implementa.

**Solución.** Alinear la versión del API con la que espera el appender:

```groovy
ext['opentelemetry.version'] = '1.55.0'
```


**Diagnóstico.** Las tres piezas deben pertenecer al mismo tren:

```powershell
gradle dependencies --configuration runtimeClasspath | Select-String "opentelemetry-api|opentelemetry-sdk|api-incubator"
```

### La telemetría no llega al OTel Collector

**Síntoma.** El appender OTLP está activo (rama `!local`) pero la telemetría no aparece en el backend.

**Causa raíz.** Puede ser varias:

- El endpoint no está configurado. Sin `management.otlp.*.endpoint` o `OTEL_EXPORTER_OTLP_ENDPOINT`, los exporters no saben a dónde exportar.
- El Collector no está alcanzable desde el pod (network policy, DNS, firewall).
- El protocolo no coincide (`grpc` vs `http/protobuf`) entre exporter y receiver.
- El Collector recibe la telemetría pero la descarta por config (filtro, memory limiter).

**Solución.** Verificar en orden:

1. `curl http://localhost:8080/actuator/env` y buscar `management.otlp.tracing.endpoint`, `.metrics.export.url`, `.logging.endpoint`.
2. `curl http://<collector>:4318/` desde el pod para verificar alcance.
3. Revisar `podman logs otel-collector` o el equivalente del deploy para ver si recibe requests.
4. Apagar temporalmente la señal con `management.otlp.logging.export.enabled=false` (y equivalentes) para descartar problemas del appender.

### El proceso arranca pero el Collector cae después

**Síntoma.** La aplicación arrancó bien y expuso los endpoints. Después de un tiempo el Collector se cae. Los logs siguen apareciendo en `stdout` pero no en el backend.

**Causa raíz.** El comportamiento esperado. Los procesadores del SDK OTel (`BatchLogRecordProcessor`, `BatchSpanProcessor`) tienen queue interna acotada. Cuando el Collector no responde, los batches se acumulan hasta que la queue satura. A partir de ahí, cada nuevo evento se descarta silenciosamente.

**Verificación.** Buscar en `stderr` mensajes del tipo:

```
WARN io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor
     Exporter failed to export batch: OtlpGrpcLogRecordExporter
```

**Solución.** El hilo de negocio no se afecta — el starter lo verifica con el test `OtlpSafetySinCollectorTest` (arranque y emisión de logs con el endpoint OTLP muerto, sin bloqueos ni excepciones). Los logs siguen apareciendo en consola. Restaurar el Collector para recuperar la exportación. Si el problema es persistente, apagar la señal con `management.otlp.*.export.enabled=false` mientras infra resuelve.

## Health checks

### Los probes de Kubernetes fallan con 404

**Síntoma.** El pod entra en CrashLoopBackOff o nunca queda Ready. Los probes reciben `404`.

**Causa raíz.** El starter no registra endpoints de health propios: el contrato de liveness y readiness son las probes nativas de Actuator, que requieren `spring-boot-starter-actuator` en el classpath.

**Solución.** Agregar Actuator al `build.gradle`, habilitar las probes y apuntar los manifiestos a los paths de Actuator:

```yaml
management:
  endpoint:
    health:
      probes:
        enabled: true
```

```yaml
livenessProbe:
  httpGet:
    path: /actuator/health/liveness
    port: management
readinessProbe:
  httpGet:
    path: /actuator/health/readiness
    port: management
```

Con `management.server.port` definido, los probes apuntan a ese puerto. Ver [Kubernetes](../integracion/kubernetes.md).

## Diagnóstico rápido

```mermaid
flowchart TD
    A[Sintoma en el log] --> B{Aparece traceId?}
    B -->|No| C[Revisar context-propagation<br/>de Async]
    B -->|Si| D{Aparece X-CORRELACION-ID?}
    D -->|No| E[Revisar filtro HTTP<br/>y patron de correlacion]
    D -->|Si| F{Logs observed-process-*?}
    F -->|No| G[Revisar aspecto:<br/>bean, public, sin this]
    F -->|Si| H[Revisar caso especifico<br/>en este documento]
```

## Vínculos

- Activar `DEBUG` temporalmente para diagnóstico profundo: [debug-dinamico.md](debug-dinamico.md).
- Buenas prácticas de niveles y anti-patrones: [niveles-de-log.md](niveles-de-log.md).
- Perfil de Logback y matriz de destinos: [../configuracion/perfiles-logback.md](../configuracion/perfiles-logback.md).
- Integración con Kubernetes y probes: [../integracion/kubernetes.md](../integracion/kubernetes.md).
