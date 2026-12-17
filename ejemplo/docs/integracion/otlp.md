[← Documentación](../README.md)

# OpenTelemetry (OTLP)

Guía para consumers del starter `platform-observability-starter` que exportan telemetría por OTLP a un collector.

## Qué es OTLP

OTLP (OpenTelemetry Protocol) es el protocolo binario definido por el proyecto OpenTelemetry para transportar tres señales:

- Trazas (`spans`).
- Métricas (`metrics`).
- Logs (`logs`).

El transporte va sobre gRPC (puerto 4317) o HTTP+protobuf (puerto 4318). Cada señal tiene su propio endpoint: `/v1/traces`, `/v1/metrics`, `/v1/logs`.

Un collector OTLP recibe las tres señales y las reenvía al backend final. El collector permite composición: filtrar, enriquecer, muestrear, dividir por destino sin tocar código de la aplicación.

**OTLP es el canal canónico único del starter.** La aplicación solo habla con el Collector; el enrutamiento al backend final (por ejemplo Cloud Logging) es responsabilidad de infra. La app no necesita credenciales ni roles IAM de Logging/Monitoring/Trace.

## Default en `!local`

El perfil `!local` (activo en cualquier ambiente desplegado) monta el `OpenTelemetryAppender` en el root logger. Sin activar nada extra, la aplicación exporta los logs por OTLP al endpoint configurado.

Para las métricas y trazas, la autoconfig estándar de Spring Boot arranca los exporters OTLP cuando el endpoint está seteado. El starter no agrega beans propios para eso.

## Cómo se conecta el appender de logs

Tres piezas participan en la señal de logs, y el starter aporta dos:

1. **Spring Boot** autoconfigura el SDK OpenTelemetry: `SdkLoggerProvider`, `BatchLogRecordProcessor` y el exporter OTLP, cuando la exportación de logs está habilitada. Boot **no instala el appender de Logback** — ese paso queda a cargo de quien lo registró.
2. **`logback-plataforma-otlp.xml`** (fragmento del starter) declara el appender `PLATAFORMA_OTLP`, un `io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender` colgado directamente del root logger. Convierte cada `LoggingEvent` en un `LogRecord` de OpenTelemetry. Captura MDC (`captureMdcAttributes=*`), `KeyValuePair` (`captureKeyValuePairAttributes=true`) y atributos de código (`captureCodeAttributes=true`).
3. **`OtlpLogbackAppenderAutoConfiguration`** (autoconfig del starter) invoca `OpenTelemetryAppender.install(openTelemetry)` al arrancar el contexto, conectando el appender con el SDK que autoconfiguró Boot.

El appender arranca "dormido": serializa eventos pero no tiene a dónde mandarlos hasta que alguien llama a `install(...)`. **Sin ese paso los logs jamás salen por OTLP aunque toda la configuración parezca correcta** — verificado contra un Collector real: llegaban métricas y trazas pero ningún log. El starter lo resuelve solo; un consumer no necesita escribir código.

**El appender OTLP no va envuelto en `AsyncAppender`.** El desacople asíncrono lo hace el `BatchLogRecordProcessor` del SDK: el appender solo captura el evento y hace `offer` a la queue interna del SDK. Un `AsyncAppender` encima sería doble buffer y, peor, dejaría al appender invisible para `OpenTelemetryAppender.install()`, que solo recorre los appenders colgados directamente de los loggers. Ver [Logging asíncrono](../funcionalidades/logging-async.md).

## Cómo apagar OTLP en `!local`

No hay perfiles especiales para apagar señales. Se usan las properties estándar de Spring Boot, una por señal:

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

Con la exportación de logs apagada, la autoconfig no construye el `SdkLoggerProvider` y el appender `PLATAFORMA_OTLP` queda registrado pero dormido. Útil en ambientes donde el Collector no está disponible aún, o para apagar una señal puntual sin tocar las otras.

## Configuración de endpoints

Spring Boot lee tres properties para el destino OTLP, una por señal:

| Property | Default | Efecto |
|---|---|---|
| `management.otlp.tracing.endpoint` | `null` | URL del endpoint de trazas. Ejemplo: `http://collector:4318/v1/traces`. |
| `management.otlp.metrics.export.url` | `null` | URL del endpoint de métricas. Ejemplo: `http://collector:4318/v1/metrics`. |
| `management.otlp.logging.endpoint` | `null` | URL del endpoint de logs. Ejemplo: `http://collector:4318/v1/logs`. |
| `management.otlp.tracing.export.enabled` | `true` cuando el endpoint está seteado | Habilita la exportación de trazas. |
| `management.otlp.metrics.export.enabled` | `true` cuando la URL está seteada | Habilita la exportación de métricas. |
| `management.otlp.logging.export.enabled` | `true` cuando el endpoint está seteado | Habilita la exportación de logs. Sin este flag en `true`, la autoconfig no construye el `SdkLoggerProvider` y el `OpenTelemetryAppender` queda dormido. |

También se aceptan las variables de entorno estándar de OpenTelemetry:

| Variable | Efecto |
|---|---|
| `OTEL_EXPORTER_OTLP_ENDPOINT` | Endpoint base. Boot lo compone con `/v1/traces`, `/v1/metrics`, `/v1/logs` según la señal. |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `http/protobuf` o `grpc`. Boot infiere del endpoint si no se define. |
| `OTEL_EXPORTER_OTLP_HEADERS` | Cabeceras extra en formato `k1=v1,k2=v2` (típicamente para tokens de vendor). |
| `OTEL_RESOURCE_ATTRIBUTES` | Resource attributes de la señal. El SDK OTel los lee siempre y sobreescribe cualquier valor con el mismo nombre. Ver [Resource attributes](../configuracion/resource-attributes.md). |

## Defaults de safety que aplica el starter

El starter agrega defaults conservadores para que un Collector lento o caído no afecte al thread de negocio:

| Property | Default del starter | Motivo |
|---|---|---|
| `management.tracing.sampling.probability` | `1.0` | Con parent-based sampler equivale a `parentbased_always_on`: respeta la decisión del parent, samplea todo lo demás. |
| `management.tracing.propagation.type` | `w3c` | Estándar OpenTelemetry (`traceparent`, `tracestate`). |
| `management.otlp.tracing.timeout` | `5s` | Timeout del export de trazas. Evita que un Collector lento acumule batches. |
| `management.otlp.tracing.compression` | `gzip` | Reduce ancho de banda al Collector. |
| `management.otlp.metrics.export.timeout` | `5s` | Timeout del export de métricas. |
| `management.otlp.logging.timeout` | `5s` | Timeout del export de logs. |
| `management.otlp.logging.compression` | `gzip` | Reduce ancho de banda. |

Todos los defaults se aplican como property source de baja prioridad. Un consumer que setea la property en su `application.yml` sobreescribe los defaults del starter.

Los procesadores del SDK (`BatchLogRecordProcessor`, `BatchSpanProcessor`) corren en threads propios. El productor del log/span solo hace `offer` a una queue interna. Si la queue satura, el SDK descarta silenciosamente (comportamiento default, seguro). El hilo de negocio nunca bloquea por I/O del exporter.

## Ejemplo completo

```yaml
spring:
  application:
    name: srv-notificaciones
  profiles:
    active: dev
management:
  otlp:
    tracing:
      endpoint: ${OTLP_TRACING_ENDPOINT:http://otel-collector:4318/v1/traces}
    metrics:
      export:
        url: ${OTLP_METRICS_ENDPOINT:http://otel-collector:4318/v1/metrics}
        step: 30s
    logging:
      endpoint: ${OTLP_LOGS_ENDPOINT:http://otel-collector:4318/v1/logs}
      export:
        enabled: true
  opentelemetry:
    resource-attributes:
      service.version: 1.2.3
```

Con esta config, la aplicación exporta las tres señales al collector y agrega `service.name=srv-notificaciones`, `service.version=1.2.3` y `deployment.environment.name=dev` (derivado del perfil activo) como resource attributes. Ver [Resource attributes](../configuracion/resource-attributes.md).

## Cómo se ve un log al llegar al Collector

Con la config del ejemplo anterior, un `observed-process-end` emitido por el aspecto llega al Collector como un log record OTLP con esta forma (representación conceptual — el debug exporter del Collector lo imprime en un formato equivalente):

```
Resource attributes:
  service.name:                srv-notificaciones
  service.version:             1.2.3
  deployment.environment.name: dev
LogRecord:
  Timestamp:      2026-08-17T14:32:05.243Z
  SeverityText:   INFO
  Body:           observed-process-end
  TraceId:        0af7651916cd43dd8448eb211c80319c   ← correlaciona con la span
  SpanId:         b7ad6b7169203331
  Attributes:
    X-CORRELACION-ID: CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00   ← del MDC
    X-ID-EVENTO:      NOTIFICACION_ENVIADA                        ← del MDC
    operation:        ENVIAR_NOTIFICACION                         ← keyValuePair
    durationMs:       142                                         ← keyValuePair
    destinatario:     usr-42                                      ← keyValuePair
```

Las claves del MDC llegan como atributos (`captureMdcAttributes=*` del appender) y los keyValuePairs de la API fluida también (`captureKeyValuePairAttributes=true`). El `TraceId` lo agrega el SDK automáticamente cuando hay una span activa — es lo que habilita el drill-down log↔trace.

Cuando el Collector exporta a Cloud Logging (exporter `googlecloud`, configuración de infra), los atributos quedan consultables en Logs Explorer con la forma `jsonPayload.<atributo>`, por ejemplo:

```
jsonPayload."X-CORRELACION-ID" = "CORR-a3f81e00-4c1b-4a2e-8b3f-6d7a2c8e9f00"
```

El mapeo exacto de nombres depende de la configuración del Collector; validar contra el ambiente de dev cuando infra lo despliegue.

## Collector local con Podman

Para probar la integración en la laptop, levantar un collector con `otel/opentelemetry-collector-contrib`. El archivo `otel-collector.yaml` con el mínimo para recibir las tres señales:

```yaml
receivers:
  otlp:
    protocols:
      http:
        endpoint: 0.0.0.0:4318
      grpc:
        endpoint: 0.0.0.0:4317

exporters:
  debug:
    verbosity: detailed

service:
  pipelines:
    traces:
      receivers: [otlp]
      exporters: [debug]
    metrics:
      receivers: [otlp]
      exporters: [debug]
    logs:
      receivers: [otlp]
      exporters: [debug]
```

Levantar el contenedor:

```powershell
podman run --rm -d `
  --name otel-collector `
  -p 4317:4317 `
  -p 4318:4318 `
  -v C:\development\otel-collector.yaml:/etc/otelcol-contrib/config.yaml:z `
  docker.io/otel/opentelemetry-collector-contrib:latest
```

Verificar que recibe:

```powershell
podman logs -f otel-collector
```

Cada log, span y métrica de la aplicación aparece en la consola del collector.

## Verificación automatizada del pipeline

El starter trae dos tests que cubren el contrato OTLP de punta a punta:

- **`CollectorE2eTest`** (tag `e2e`): levanta un `otel/opentelemetry-collector` real con Podman y verifica que los logs, las trazas y las métricas de una operación `@ObservedProcess` llegan al Collector, con la correlación de negocio como atributo del log record. Es auto-skippable: si Podman no está disponible o su máquina no corre, el test se marca como saltado — nunca falla por infraestructura ausente.
- **`OtlpSafetySinCollectorTest`**: verifica que un Collector inaccesible no afecta al hilo de negocio — la aplicación arranca con el appender OTLP apuntando a un puerto muerto, los logs siguen saliendo por consola y las operaciones no bloquean ni lanzan.

Este e2e existe porque la configuración de logs OTLP puede *parecer* correcta y aun así no emitir nada (appender sin `install(...)`). Si se modifica el pipeline de logs del starter, correr el e2e contra un Collector real es la única verificación completa.

## Warning: versiones desalineadas del appender

El appender de instrumentación (`opentelemetry-logback-appender-1.0`) debe estar alineado con la versión del SDK OpenTelemetry que gobierna el `opentelemetry-bom` del catálogo corporativo. Una desalineación produce errores de linkage en runtime, típicamente `NoSuchMethodError` sobre métodos del SDK como `LogRecordBuilder.setException`. Si aparece un `NoSuchMethodError` en el pipeline de logs, revisar con `gradle dependencies` que el appender y el resto de artefactos `io.opentelemetry.*` resuelvan a versiones del mismo tren.

## Warning: emisión múltiple del mismo log

OTLP es el único canal de logs remoto del starter, así que la aplicación por sí sola no duplica. La duplicación aparece cuando un agente de nodo (fluentbit, Ops Agent) rasca el stdout del pod y lo publica al mismo backend al que el Collector ya reenvía los logs OTLP:

```mermaid
flowchart LR
    App[Aplicación] -->|OTLP| Collector[OTel Collector] --> Backend[Cloud Logging]
    App -->|stdout consola humana| Agente[Agente de nodo] --> Backend
```

Cada `log.info(...)` viaja dos veces. La factura de ingesta y los conteos de dashboards quedan inflados.

Regla operativa:

- Un solo destino final de logs por ambiente. Coordinar con infra: o el agente excluye los pods que exportan por OTLP (exclusion filter), o se apaga la señal de logs con `management.otlp.logging.export.enabled=false` y la ingesta queda a cargo del agente.
- Las trazas y métricas OTLP no colisionan con la ingesta de stdout (son señales distintas). La duplicación aplica solo a la señal `logs`.

## Enlaces relacionados

- [Perfiles de Logback](../configuracion/perfiles-logback.md): matriz de ambientes.
- [Resource attributes de OpenTelemetry](../configuracion/resource-attributes.md).
- [Kubernetes](kubernetes.md): manifiestos con variables de entorno OTLP.
