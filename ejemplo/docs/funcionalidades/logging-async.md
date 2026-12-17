[← Documentación](../README.md)

# Logging asíncrono

Este documento describe cómo el starter desacopla la emisión de logs del hilo de negocio: `AsyncAppender` de Logback para la consola humana, y la queue del SDK OpenTelemetry para el canal OTLP. Cubre el trade-off entre saturación y pérdida de logs y cómo sobrescribir los defaults.

## Qué es

Cada canal de logs tiene su propio mecanismo de desacople:

- **`PLATAFORMA_CONSOLE_HUMANA`** está envuelto con `AsyncAppender` de Logback. El productor del log (un `@Service`, un controller, el aspecto) hace `log.info(...)` y vuelve inmediatamente; la serialización y la escritura a stdout ocurren en el hilo del `AsyncAppender`.
- **`PLATAFORMA_OTLP`** **no** está envuelto en `AsyncAppender`, y no debe estarlo. El desacople lo hace el `BatchLogRecordProcessor` del SDK OpenTelemetry: el appender solo captura el evento y hace `offer` a la queue interna del SDK; el batching y el export corren en threads propios. Un `AsyncAppender` encima sería doble buffer y, peor, dejaría al appender invisible para `OpenTelemetryAppender.install()`, que solo recorre los appenders colgados directamente de los loggers — con el wrapper, los logs no llegan al Collector. Ver [OTLP](../integracion/otlp.md).

En ningún caso el hilo de negocio paga el I/O del destino.

## Por qué

- Aísla al hilo de negocio del costo de I/O de los appenders.
- Evita que un problema en el destino (stdout lento, colector OTLP caído) frene el request HTTP.
- Permite absorber picos de tráfico sin bloquear.

## Configuración del starter (consola humana)

La política de `AsyncAppender` aplica a la consola humana:

```xml
<appender name="PLATAFORMA_CONSOLE_HUMANA" class="ch.qos.logback.classic.AsyncAppender">
    <queueSize>8192</queueSize>
    <discardingThreshold>0</discardingThreshold>
    <neverBlock>false</neverBlock>
    <includeCallerData>false</includeCallerData>
    <appender-ref ref="PLATAFORMA_CONSOLE_HUMANA_SYNC"/>
</appender>
```

| Parámetro | Valor | Efecto |
|---|---|---|
| `queueSize` | `8192` | Cantidad máxima de eventos pendientes en la queue. Tolera picos sin bloquear. |
| `discardingThreshold` | `0` | Nunca descartar eventos por severidad. Con el default `queueSize / 5`, Logback descarta INFO/DEBUG cuando la queue llega a ese umbral. Con `0`, todos los eventos entran a la queue mientras haya espacio. |
| `neverBlock` | `false` | Cuando la queue se llena, el appender bloquea al productor hasta drenar. Alternativa: `true` descarta silenciosamente. |
| `includeCallerData` | `false` | No capturar el stack del productor al momento de emitir. Ahorra el costo de reflection. |

## Trade-off saturación vs pérdida

Los dos parámetros que definen el comportamiento bajo carga extrema son `queueSize` y `neverBlock`. Cuatro combinaciones posibles:

| `queueSize` | `neverBlock` | Comportamiento bajo saturación |
|---|---|---|
| Bajo (default 256) | `false` | Bloquea rápido. Los logs frenan al servicio. |
| Alto (8192, default del starter) | `false` | Tolera picos. Bloquea solo si la queue se llena por completo por más tiempo del drenable. **Prioriza no perder logs.** |
| Bajo | `true` | Pierde logs rápido bajo carga. |
| Alto | `true` | Tolera picos. Cuando se llena, pierde silenciosamente. **Prioriza no frenar al servicio.** |

El default del starter (`8192` + `false`) elige no perder logs. Un pico corto de 8000 eventos entra a la queue y drena sin bloquear. Un pico sostenido que llena la queue por completo bloquea al productor.

**Warning.** Bajo carga extrema, el bloqueo puede propagarse: un `log.info(...)` que bloquea frena el request; múltiples requests bloqueados agotan el pool de Tomcat. En ese escenario, cambiar a `neverBlock=true` privilegia la disponibilidad del servicio a costa de perder observabilidad.

## Cómo cambiar defaults

El starter provee `logback-spring.xml` default. Un consumer que necesita otros parámetros crea su propio `logback-spring.xml` en `src/main/resources/`. Spring Boot lo detecta y lo aplica en vez del default del starter.

### Sobrescribir queueSize

```xml
<configuration>
    <include resource="org/springframework/boot/logging/logback/defaults.xml"/>

    <appender name="MI_CONSOLE_SYNC" class="ch.qos.logback.core.ConsoleAppender">
        <encoder>
            <pattern>%d{HH:mm:ss.SSS} %-5level [%X{X-CORRELACION-ID:-}] %logger{36} - %msg%n%throwable</pattern>
        </encoder>
    </appender>

    <appender name="MI_CONSOLE" class="ch.qos.logback.classic.AsyncAppender">
        <queueSize>65536</queueSize>
        <discardingThreshold>0</discardingThreshold>
        <neverBlock>false</neverBlock>
        <includeCallerData>false</includeCallerData>
        <appender-ref ref="MI_CONSOLE_SYNC"/>
    </appender>

    <root level="INFO">
        <appender-ref ref="MI_CONSOLE"/>
    </root>
</configuration>
```

### Cambiar a `neverBlock=true`

Un consumer que prefiere perder logs antes que frenar el servicio bajo carga extrema:

```xml
<appender name="MI_CONSOLE" class="ch.qos.logback.classic.AsyncAppender">
    <queueSize>8192</queueSize>
    <discardingThreshold>0</discardingThreshold>
    <neverBlock>true</neverBlock>
    <includeCallerData>false</includeCallerData>
    <appender-ref ref="MI_CONSOLE_SYNC"/>
</appender>
```

Bajo saturación, el appender descarta silenciosamente. La aplicación no se entera. La observabilidad se degrada pero el servicio sigue respondiendo.

### Reusar los fragmentos del starter con overrides

Un consumer puede incluir los fragmentos del starter y solo modificar la política de la queue redefiniendo un appender con el mismo nombre. La última definición gana:

```xml
<configuration>
    <include resource="org/springframework/boot/logging/logback/defaults.xml"/>
    <include resource="logback-plataforma-consola-humana.xml"/>

    <!-- Redefinir PLATAFORMA_CONSOLE_HUMANA con otros parametros -->
    <appender name="PLATAFORMA_CONSOLE_HUMANA" class="ch.qos.logback.classic.AsyncAppender">
        <queueSize>32768</queueSize>
        <discardingThreshold>0</discardingThreshold>
        <neverBlock>true</neverBlock>
        <includeCallerData>false</includeCallerData>
        <appender-ref ref="PLATAFORMA_CONSOLE_HUMANA_SYNC"/>
    </appender>

    <root level="INFO">
        <appender-ref ref="PLATAFORMA_CONSOLE_HUMANA"/>
    </root>
</configuration>
```

## Warning: `includeCallerData=true`

El default del starter es `includeCallerData=false`. Cambiar a `true` captura el stack del hilo productor al momento de emitir el log. Habilita campos como `class`, `method`, `file`, `line` en el encoder.

**Costo.** La captura del stack requiere reflection sobre `Thread.currentThread().getStackTrace()` en el hilo productor, **antes** de que el evento entre a la queue del `AsyncAppender`. El trabajo caro pasa en el hilo de negocio, anulando parte del beneficio del `AsyncAppender`.

Además, un `LoggingEvent` con caller data ocupa más memoria en la queue. Con `queueSize=8192`, cada evento pesa más — el consumo total sube.

Recomendación: dejar `includeCallerData=false`. Si se necesita el origen del log, usar `%class{36}` en el pattern del encoder o los datos que el `HandlerLogsProcesoObservado` ya reporta para excepciones (`errorOriginClass`, `errorOriginMethod`, `errorOriginLine`).

## Cadena OTLP

El appender `PLATAFORMA_OTLP` no usa `AsyncAppender`: el desacople vive en el SDK. La cadena queda:

```mermaid
sequenceDiagram
    participant N as Hilo de negocio
    participant O as OpenTelemetryAppender PLATAFORMA_OTLP
    participant B as BatchLogRecordProcessor (SDK)
    participant E as OTLP exporter
    participant C as Collector

    N->>O: log.info("...")
    O->>B: offer a la queue interna del SDK
    O-->>N: return inmediato
    B->>E: batch periodico (thread propio)
    E->>C: export
```

La única queue del canal OTLP es la interna del `BatchLogRecordProcessor`. Si el Collector no responde y la queue satura, el SDK descarta silenciosamente (comportamiento default, seguro): el hilo de negocio nunca bloquea por I/O del exporter. El test `OtlpSafetySinCollectorTest` del starter verifica exactamente este comportamiento con un Collector inaccesible.

El trade-off del canal OTLP es fijo: bajo saturación **pierde logs, jamás bloquea** — al revés que la consola humana con `neverBlock=false`. Los parámetros de batching se ajustan con las properties estándar del SDK OTel si hace falta, no con XML de Logback.

## Casos borde

### Los logs se dejan de emitir bajo carga

Con `neverBlock=false` y `queueSize=8192`, la queue se llena por más tiempo del drenable. El productor bloquea. Los logs entran cuando la queue drena.

Diagnóstico: revisar métricas del appender (`logback.events` de Micrometer) para ver la tasa de emisión vs la tasa de drenado. Si son iguales pero el volumen supera lo que el destino puede procesar, subir `queueSize` no resuelve — hay que subir el throughput del destino o cambiar a `neverBlock=true`.

### Los logs aparecen fuera de orden

El `AsyncAppender` respeta el orden de emisión dentro de un mismo hilo. Entre hilos, el orden depende del scheduling. Un pod con múltiples hilos concurrentes puede mostrar líneas de dos requests entrelazadas — es esperado. El `X-CORRELACION-ID` en el MDC permite reconstruir el orden por request.

### Un test unitario no ve los logs

El `AsyncAppender` requiere flush explícito antes de leer el buffer del appender destino. Configurar el appender sync directamente en tests, o llamar a `context.stop()` al final del test para forzar flush.

### Cambio de `queueSize` sin restart

Logback recarga cambios del `logback-spring.xml` si `<configuration scan="true">` está activo. Verificar el default de Spring Boot antes de asumir el comportamiento.

### Cierre abrupto del pod

`AsyncAppender` intenta drenar la queue durante el shutdown de Logback (`context.stop()`). El canal OTLP drena por su lado: el shutdown del SDK hace flush del `BatchLogRecordProcessor`. Un `kill -9` no da tiempo a ninguno de los dos. Los eventos en las queues se pierden. Kubernetes con `terminationGracePeriodSeconds` alto reduce el riesgo.

## Enlaces

- [Perfiles de Logback](../configuracion/perfiles-logback.md)
- [OpenTelemetry (OTLP)](../integracion/otlp.md)
- [Masking de PII](masking-pii.md) — el masking ocurre en origen, antes de que el evento entre a la queue.
