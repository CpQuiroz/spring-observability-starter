[← Documentación](../README.md)

# Perfiles de Logback

El starter provee un `logback-spring.xml` default. El archivo decide qué appenders quedan activos en el root logger según los perfiles de Spring activos en el proceso.

La política es simple: **los perfiles de Spring son ambientes, no feature-toggles**. Un servicio corre con `local` en la laptop y con `dev`, `qa` o `prod` desplegado. Cualquier ajuste fino (apagar una señal, cambiar el formato) se hace con properties estándar de Spring Boot, no con perfiles adicionales.

## Matriz

| Perfil | Consola humana | OTLP | Cuándo aplica |
|---|---|---|---|
| `local` | sí, con color | — | Laptop del desarrollador. `gradle bootRun` o el IDE. |
| `!local` (dev/qa/prod) | sí | sí | Cualquier ambiente desplegado. |

- **Consola humana**: respaldo forense para `kubectl logs` / `podman logs` y desarrollo. Los colores ANSI dependen de `spring.output.ansi.enabled` (con `detect`, el default de Spring, solo aparecen cuando stdout es un TTY).
- **OTLP**: canal canónico de telemetría. `OpenTelemetryAppender` → OpenTelemetry Collector → backend final (por ejemplo Cloud Logging). El enrutamiento después del Collector es responsabilidad de infra.

## Cómo activar cada perfil

```powershell
$env:SPRING_PROFILES_ACTIVE = "local"
```

En `application.yml`:

```yaml
spring:
  profiles:
    active: dev
```

Por convención Spring, cuando `SPRING_PROFILES_ACTIVE` no incluye `local`, aplica la rama `!local`. Un proceso sin ningún perfil explícito también cae en `!local`.

## Apagar señales sin perfiles

Para apagar la exportación OTLP no hay perfiles especiales. Se usan las properties estándar de Spring Boot, una por señal:

```yaml
management:
  otlp:
    logging:
      export:
        enabled: false
    tracing:
      export:
        enabled: false
    metrics:
      export:
        enabled: false
```

Con `management.otlp.logging.export.enabled=false`, la autoconfig de Boot no construye el `SdkLoggerProvider` y el appender `PLATAFORMA_OTLP` queda registrado pero dormido: no emite nada. Trazas y métricas se apagan con sus flags equivalentes.

## Formato de la consola

El formato de la consola se elige con una property, sin perfiles y sin tocar código:

```yaml
plataforma:
  observability:
    logging:
      console: gcp-json
```

| Valor | Efecto |
|---|---|
| (sin definir) o `human` | Texto legible para `kubectl logs` y desarrollo. Default. |
| `gcp-json` | JSON con la forma que Cloud Logging entiende al leer stdout. |
| `ecs`, `logstash`, `gelf` | Formatos de logging estructurado nativos de Spring Boot. |
| Un nombre de clase | Un `StructuredLogFormatter` propio del consumer. |

Un valor no reconocido cae al formato humano en vez de abortar el arranque: la property se administra desde un config server, y un typo no debe dejar al servicio sin arrancar.

**El starter es dueño de la configuración de logging.** Esa es la estandarización: el consumer no escribe XML de Logback, configura por property y obtiene el mismo comportamiento que el resto del ecosistema. Por eso el formato se elige con `plataforma.observability.logging.console` y no con `logging.structured.format.console` de Spring Boot, que solo actúa sobre la configuración default de Boot — la que el `logback-spring.xml` del starter reemplaza.

Un consumer con requisitos que el starter no cubre (archivos rotados, syslog) escribe su propio `logback-spring.xml` e incluye los fragmentos del starter para conservar el comportamiento estándar. Ver [Sobreescribir el default](#sobreescribir-el-default-con-tu-propio-logback-springxml).

### `gcp-json`: logs con estructura mientras no hay Collector

Es un formato de transición. Un servicio que todavía no tiene un OpenTelemetry Collector al que exportar puede emitir logs con campos consultables desde el primer día:

- En GKE y Cloud Run el agente de nodo ya recoge stdout. Al ser JSON, la línea se ingesta como `jsonPayload` en vez de `textPayload`, y Cloud Logging respeta `severity`, `time` y `logging.googleapis.com/trace`.
- El MDC `X-CORRELACION-ID` sale como `correlationId` y `X-ID-EVENTO` como `eventId`. El resto del MDC y los keyValuePairs de `@ObservedProcess` viajan con su nombre.
- Para vincular el log a la traza hace falta el id de proyecto, que se toma de `plataforma.observability.logging.gcp-project-id`, `spring.cloud.gcp.project-id` o `GOOGLE_CLOUD_PROJECT`. Sin él, la línea sale igual pero sin vincular.

No trae dependencias de GCP ni necesita credenciales o roles IAM de Logging en el pod, a diferencia del `LoggingAppender` directo a la API que [ADR-004](../adr/ADR-004-consola-texto-plano-y-otlp-canonico.md) descarta.

Cuando el Collector exista, se quita la property del config server y se reinicia: la consola vuelve al formato humano y el canal canónico pasa a ser OTLP. Sin cambios de código ni de anotaciones.

## Fragmentos `logback-plataforma-*.xml`

El default se apoya en dos fragmentos reutilizables. Un consumer que sobreescribe el `logback-spring.xml` puede importarlos individualmente con `<include resource="..."/>`.

### `logback-plataforma-consola-humana.xml`

Registra el appender `PLATAFORMA_CONSOLE`. Formato de línea legible para `kubectl logs` y desarrollo local. El pattern lleva `HH:mm:ss.SSS`, nivel, `X-CORRELACION-ID` del MDC, logger de la clase y los keyValuePairs de la API fluida (`%kvp` — los campos de los logs `observed-process-*`). Envuelto en `AsyncAppender` con `queueSize=8192`.

Con ese pattern, un log común y uno del aspecto se ven así:

```
14:32:05.201 INFO  [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - Notificación ntf-881 guardada para usr-42
14:32:05.243 INFO  [CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00] c.e.n.aplicacion.EnviarNotificacion - observed-process-end operation="ENVIAR_NOTIFICACION" method="ejecutar" durationMs="142"
```

La correlación entre corchetes sale del MDC: ningún log necesita agregarla a mano.

### `logback-plataforma-otlp.xml`

Registra el appender `PLATAFORMA_OTLP`: un `OpenTelemetryAppender` con captura de atributos MDC (`captureMdcAttributes=*`) y de key-value pairs, colgado directamente del root — **sin** envoltorio `AsyncAppender` (el desacople asíncrono lo hace el `BatchLogRecordProcessor` del SDK, y un wrapper dejaría al appender invisible para `OpenTelemetryAppender.install()`). Spring Boot construye el `SdkLoggerProvider` cuando la exportación de logs OTLP está habilitada, y `OtlpLogbackAppenderAutoConfiguration` del starter instala el appender contra ese SDK al arrancar. Sin exportación habilitada, el appender queda dormido. Ver [OTLP](../integracion/otlp.md).

## Qué appender queda en el root

```mermaid
flowchart TD
    Start[SPRING_PROFILES_ACTIVE]
    Start --> Local{local?}
    Local -- si --> RootLocal[PLATAFORMA_CONSOLE]
    Local -- no --> RootDesplegado[PLATAFORMA_CONSOLE + PLATAFORMA_OTLP]
```

Ningún appender bloquea al hilo de negocio: la consola humana corre en `AsyncAppender`, y el canal OTLP desacopla en la queue del `BatchLogRecordProcessor` del SDK. La misma línea entra a cada appender una vez. No hay duplicación entre destinos distintos (stdout y Collector OTLP). Ver [Logging asíncrono](../funcionalidades/logging-async.md).

## Sobreescribir el default con tu propio `logback-spring.xml`

Un consumer con requisitos distintos (appender corporativo, archivos rotados, syslog, layout propio) crea su `src/main/resources/logback-spring.xml`. Spring Boot lo detecta y ya no aplica el default del starter.

Para preservar las capacidades del starter, incluir los fragmentos que hagan falta:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<configuration>
    <include resource="org/springframework/boot/logging/logback/defaults.xml"/>

    <springProfile name="local">
        <include resource="logback-plataforma-consola-humana.xml"/>
        <root level="INFO">
            <appender-ref ref="PLATAFORMA_CONSOLE"/>
        </root>
    </springProfile>

    <springProfile name="!local">
        <include resource="logback-plataforma-consola-humana.xml"/>
        <include resource="logback-plataforma-otlp.xml"/>
        <root level="INFO">
            <appender-ref ref="PLATAFORMA_CONSOLE"/>
            <appender-ref ref="PLATAFORMA_OTLP"/>
        </root>
    </springProfile>

    <appender name="ARCHIVO_ROTADO" class="ch.qos.logback.core.rolling.RollingFileAppender">
        <!-- appender propio del consumer -->
    </appender>

    <root>
        <appender-ref ref="ARCHIVO_ROTADO"/>
    </root>
</configuration>
```

Quien sobreescribe el default asume dos cosas:

- **Conservar el `<include>` de `logback-plataforma-otlp.xml`** en los ambientes desplegados. Sin él, los logs no llegan al Collector aunque las properties OTLP estén configuradas.
- **Perder el toggle de formato de consola.** El ejemplo de arriba fija el fragmento humano, así que `plataforma.observability.logging.console` deja de tener efecto. Para conservarlo, incluir el fragmento por variable igual que el default del starter:

```xml
<springProperty scope="context" name="PLATAFORMA_CONSOLE_FRAGMENT"
                source="plataforma.observability.logging.console-fragment"
                defaultValue="logback-plataforma-consola-humana.xml"/>
<springProperty scope="context" name="PLATAFORMA_CONSOLE_FORMAT"
                source="plataforma.observability.logging.console-format-id"
                defaultValue=""/>
<include resource="${PLATAFORMA_CONSOLE_FRAGMENT}"/>
```

El camino estándar es no escribir XML: el starter cubre consola y OTLP por property, y ese es el punto de tenerlo centralizado.

## Links relacionados

- [Properties del starter](properties.md) para el detalle de cada property `plataforma.observability.*`.
- [Resource attributes de OpenTelemetry](resource-attributes.md) para `service.name`, `service.version`, `deployment.environment.name`.
- [OpenTelemetry (OTLP)](../integracion/otlp.md) para la configuración del appender OTLP y el collector.
