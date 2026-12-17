[← Documentación](../README.md)

# Kubernetes

Guía para consumers del starter `platform-observability-starter` que despliegan en Kubernetes (GKE o cluster on-prem). Cubre health probes, puerto separado de management, graceful shutdown y el manifiesto de referencia.

## Health probes: probes nativas de Actuator

El starter no registra endpoints de health propios. Los probes usan las probes nativas de Spring Boot Actuator, que exponen los health groups `liveness` y `readiness`:

```yaml
management:
  endpoint:
    health:
      probes:
        enabled: true
```

Con esa property, Boot expone (Actuator llega con el starter):

- `/actuator/health/liveness` — estado del proceso (`LivenessStateHealthIndicator`). No incluye dependencias externas: una DB caída no debe reiniciar el pod.
- `/actuator/health/readiness` — capacidad de recibir tráfico (`ReadinessStateHealthIndicator`). Puede agrupar indicators de dependencias con `management.endpoint.health.group.readiness.include`.

**El starter ya activa esta property**, con la precedencia más baja posible. Boot la deja en `false` salvo que detecte Kubernetes o Cloud Foundry, y ese default produce ambientes que no se parecen: las probes existen en el pod y no en la laptop ni en CI, así que un manifiesto mal apuntado se descubre el día del despliegue. Declararla no hace daño — documenta la intención — pero no es necesaria. Para apagarlas, `false` explícito gana sobre el default del starter.

Activarlas no agrega superficie expuesta: `/actuator/health` ya viene en la lista de exposición por defecto de Boot, los grupos son de solo lectura y `show-details` sigue en `never`.

Ejemplo de configuración de probes en el `Deployment`:

```yaml
livenessProbe:
  httpGet:
    path: /actuator/health/liveness
    port: 9090
  initialDelaySeconds: 30
  periodSeconds: 10
  timeoutSeconds: 3
  failureThreshold: 3
readinessProbe:
  httpGet:
    path: /actuator/health/readiness
    port: 9090
  initialDelaySeconds: 10
  periodSeconds: 5
  timeoutSeconds: 3
  failureThreshold: 3
```

**Nota.** El starter no expone endpoints de health propios: un `200` estático que no valida dependencias es salud falsa, y montarlo en `/` colisiona con el espacio de rutas de la aplicación. Los probes apuntan a `/actuator/health/liveness` y `/actuator/health/readiness`, que sí consultan los health indicators reales del servicio.

## Puerto separado de management

**La lista de exposición la declara el consumer, no el starter.** Son dos motivos: `include` reemplaza en vez de sumar, así que un default del starter haría que el consumer pierda sin aviso lo que el starter puso al declarar la suya; y `loggers` es un endpoint de escritura — un `POST /actuator/loggers/{paquete}` cambia niveles en caliente — cuyo riesgo depende de que el puerto de management esté separado, cosa que el starter no puede garantizar.

Antipatrón: exponer `/actuator/*` en el puerto de negocio (8080). Un balanceador mal configurado o un cliente externo puede llegar a `/actuator/env`, `/actuator/heapdump` o `/actuator/loggers` y leer configuración sensible o cambiar niveles de log sin autorización.

Recomendación: separar el puerto de management del puerto de negocio y no exponer el puerto de management fuera del cluster.

```yaml
server:
  port: 8080
management:
  server:
    port: 9090
  endpoint:
    health:
      probes:
        enabled: true
  endpoints:
    web:
      exposure:
        include: ["health", "info", "metrics", "loggers", "prometheus"]   # la declara el consumer
```

Con `management.server.port=9090`, los endpoints de Actuator (incluidas las probes) viven en `9090`. El puerto `8080` sirve solo tráfico de negocio.

Los probes de Kubernetes apuntan a `9090`. El `Service` externo publica solo `8080`.

## Ejemplo completo: Deployment

Manifiesto para un servicio que consume el starter en GKE con destino OTLP (default en `!local`) y endpoint del Collector configurado. La app solo habla con el Collector: no necesita IAM de Logging, Monitoring ni Trace — el enrutamiento al backend es responsabilidad del Collector (infra).

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: srv-notificaciones
  namespace: mi-plataforma
  labels:
    app: srv-notificaciones
spec:
  replicas: 2
  selector:
    matchLabels:
      app: srv-notificaciones
  template:
    metadata:
      labels:
        app: srv-notificaciones
    spec:
      serviceAccountName: ksa-notificaciones
      terminationGracePeriodSeconds: 60
      containers:
        - name: app
          image: registry.example.com/srv-notificaciones:1.2.0
          ports:
            - name: http
              containerPort: 8080
            - name: management
              containerPort: 9090
          env:
            - name: SPRING_PROFILES_ACTIVE
              value: "prod"
            - name: OTEL_EXPORTER_OTLP_ENDPOINT
              value: "http://otel-collector.observability.svc.cluster.local:4318"
            - name: OTEL_RESOURCE_ATTRIBUTES
              value: "service.namespace=integraciones"
            - name: JAVA_TOOL_OPTIONS
              value: "-XX:MaxRAMPercentage=75.0"
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: management
            initialDelaySeconds: 30
            periodSeconds: 10
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: management
            initialDelaySeconds: 10
            periodSeconds: 5
          resources:
            requests:
              cpu: "200m"
              memory: "512Mi"
            limits:
              cpu: "1000m"
              memory: "1Gi"
---
apiVersion: v1
kind: ServiceAccount
metadata:
  name: ksa-notificaciones
  namespace: mi-plataforma
---
apiVersion: v1
kind: Service
metadata:
  name: srv-notificaciones
  namespace: mi-plataforma
spec:
  selector:
    app: srv-notificaciones
  ports:
    - name: http
      port: 80
      targetPort: 8080
```

Con `SPRING_PROFILES_ACTIVE=prod`, `deployment.environment.name=prod` se deriva automáticamente del perfil (ver [Resource attributes](../configuracion/resource-attributes.md)).

## ConfigMap con override de `application.yml`

Cambiar configuración sin rebuild de imagen: montar un `ConfigMap` con `application.yml` en `/config/`. Spring Boot lo lee automáticamente por su convención de `spring.config.additional-location`.

```yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: srv-notificaciones-config
  namespace: mi-plataforma
data:
  application.yml: |
    logging:
      level:
        com.ejemplo.notificaciones: INFO
        org.springframework.web: WARN
    plataforma:
      observability:
        headers:
          extra:
            - name: X-TENANT-ID
              propagate: true
              pattern: "^[a-z]{2,10}$"
```

Montar en el `Deployment`:

```yaml
env:
  - name: SPRING_CONFIG_ADDITIONAL_LOCATION
    value: "file:/config/"
volumeMounts:
  - name: config
    mountPath: /config
    readOnly: true
volumes:
  - name: config
    configMap:
      name: srv-notificaciones-config
```

## Recursos: requests y limits sugeridos

Punto de partida para un servicio Spring Boot 3.5 con este starter. Ajustar en base a métricas reales.

| Recurso | Request | Limit | Nota |
|---|---|---|---|
| CPU | `200m` | `1000m` | El arranque de Spring Boot pide CPU; el limit alto reduce el tiempo de startup. Al régimen, el uso baja. |
| Memoria | `512Mi` | `1Gi` | Con `-XX:MaxRAMPercentage=75.0`, la JVM usa hasta `768Mi` del limit. Deja margen para off-heap y metaspace. |

Para servicios con alto tráfico o cargas de trabajo grandes (batch, mensajería), medir con las métricas del pipeline y ajustar. No copiar limits ciegamente entre servicios.

## Graceful shutdown

El `AsyncAppender` de la consola humana tiene `queueSize=8192`; el canal OTLP tiene su propia queue en el `BatchLogRecordProcessor` del SDK. En un `SIGTERM`, Kubernetes espera `terminationGracePeriodSeconds` (default `30s`) antes del `SIGKILL`. Si alguna queue todavía tiene eventos pendientes al momento del `SIGKILL`, esos logs se pierden.

Habilitar graceful shutdown en Boot:

```yaml
server:
  shutdown: graceful
spring:
  lifecycle:
    timeout-per-shutdown-phase: 30s
```

Con `server.shutdown=graceful`, Spring Boot detiene el `HttpServletContainer` y espera que los requests en vuelo terminen. El `timeout-per-shutdown-phase` limita el tiempo por fase del lifecycle; el `AsyncAppender` se drena durante la fase de shutdown de Logback.

El `terminationGracePeriodSeconds` del pod debe ser mayor que el `timeout-per-shutdown-phase` para dar margen. `60s` de pod y `30s` de shutdown-phase es un baseline sano.

## Ciclo de vida del pod

```mermaid
sequenceDiagram
    participant K as kubelet
    participant P as Pod
    participant App as Spring Boot
    participant Q as AsyncAppender queue

    K->>P: SIGTERM
    P->>App: contextClosed
    App->>App: stop() servidor HTTP<br/>(deja de aceptar conexiones)
    App->>App: espera requests en vuelo<br/>(timeout-per-shutdown-phase)
    App->>Q: drena queue (flush)
    Q-->>App: OK
    App->>P: exit 0
    Note over K,P: si el pod no salió en<br/>terminationGracePeriodSeconds
    K->>P: SIGKILL
    Note over P: logs pendientes en queue<br/>se pierden
```

## Warning: `AsyncAppender` y saturación en `SIGTERM`

El `AsyncAppender` de la consola humana va con `neverBlock=false`. Si el productor emite logs más rápido de lo que el appender los drena y la queue de `8192` se satura, el hilo del productor **bloquea** hasta que la queue libere espacio. (El canal OTLP no bloquea: bajo saturación, el SDK descarta silenciosamente.)

Durante un `SIGTERM` con backlog grande, el bloqueo puede exceder el `terminationGracePeriodSeconds` y disparar el `SIGKILL`. Los requests en vuelo se cortan.

Mitigaciones:

- Ampliar `terminationGracePeriodSeconds` a `60-120s` para dar tiempo al drenado.
- Cambiar `neverBlock=true` en un `logback-spring.xml` propio del consumer si es preferible perder logs bajo carga extrema antes que bloquear.
- Subir `queueSize` a `16384` o más si el servicio tiene picos legítimos.
- Reducir el volumen: bajar `logging.level.*` de paquetes ruidosos (`org.springframework.web`, `org.hibernate.SQL`).

## Enlaces relacionados

- [OpenTelemetry (OTLP)](otlp.md): canal canónico de telemetría y configuración del Collector.
- [Logging asíncrono](../funcionalidades/logging-async.md): desacople por canal (`AsyncAppender` en consola, queue del SDK en OTLP).
- [Resource attributes](../configuracion/resource-attributes.md): derivación de `deployment.environment.name`.
