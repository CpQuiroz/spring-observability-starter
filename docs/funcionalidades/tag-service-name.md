[← Documentación](../README.md)

# Tag global `service.name` en métricas

Este documento describe el `MeterRegistryCustomizer` que el starter registra para agregar el tag `service.name` a todas las métricas del proceso.

## Qué hace

`MetricsAutoConfiguration` registra un `MeterRegistryCustomizer<MeterRegistry>` que agrega el tag común `service.name` con el valor de `spring.application.name` a cada métrica producida por el proceso.

Efecto: toda métrica que sale del `MeterRegistry` (JVM, HTTP, `@ObservedProcess`, custom del consumer) lleva `service.name=<nombre-del-servicio>` como tag.

El nombre `service.name` sigue la convención de resource attributes de OpenTelemetry. Los backends OTel-native lo interpretan directamente y los backends que esperan otro nombre pueden remapearlo en el collector.

## Motivación

Los dashboards y consultas de métricas necesitan filtrar por servicio. Sin tag común, cada tipo de métrica queda con su convención propia:

- Métricas JVM: sin tag de servicio por defecto.
- Métricas HTTP: `uri`, `method`, `status`, sin nombre del servicio.
- Métricas Micrometer del aspecto: `operation`, `outcome`, sin nombre del servicio.
- Métricas custom: depende de quien las declara.

Con el tag `service.name` global, todas las métricas se filtran por servicio con una sola clave.

## Cómo se activa

Con `micrometer-core` en el classpath (llega transitivo con Actuator), el customizer se registra automáticamente. No requiere configuración adicional.

El `MeterRegistry` lo aporta `spring-boot-starter-actuator`, que llega con el starter.

## Fallback `unknown`

Si `spring.application.name` no está definido, el customizer usa `unknown`.

```java
String nombreAplicacion = environment.getProperty("spring.application.name", "unknown");
```

**Warning.** Con `unknown` como valor, todas las métricas del proceso terminan en el mismo bucket que otros procesos sin nombre. El filtrado por servicio deja de funcionar. Configurar siempre `spring.application.name`:

```yaml
spring:
  application:
    name: srv-notificaciones
```

## Opt-out

```yaml
plataforma:
  observability:
    metrics:
      tag-service-name-enabled: false
```

Con `false`, el customizer no se registra. Las métricas salen sin el tag `service.name`.

Un consumer que declara su propio `MeterRegistryCustomizer<MeterRegistry>` con la misma responsabilidad puede desactivar el del starter para evitar duplicación.

## Ejemplo query

En PromQL:

```
histogram_quantile(0.95,
  sum by (le, operation) (
    rate(plataforma_observed_process_seconds_bucket{service_name="srv-notificaciones"}[5m])
  )
)
```

En Grafana con Prometheus datasource, un dashboard puede tener el selector `$service_name` como variable dropdown, listando todos los valores del tag.

Notar que Prometheus reemplaza el `.` del tag OTel por `_` al serializar el nombre de la métrica. En OTLP-native el tag viaja como `service.name` sin cambio.

## Cómo agregar tags custom adicionales

Un consumer que necesita otros tags globales (por ejemplo `region`, `deployment.environment.name`) declara su propio `MeterRegistryCustomizer` como bean adicional. Los customizers son aditivos — el del starter y el del consumer se aplican al mismo `MeterRegistry`.

```java
@Configuration
public class ConfiguracionMetricasCustom {

  @Bean
  public MeterRegistryCustomizer<MeterRegistry> tagsCorporativosCustomizer(
      Environment environment) {
    String ambiente = environment.getProperty("plataforma.ambiente", "dev");
    String region = environment.getProperty("plataforma.region", "santiago");
    return registry -> registry.config().commonTags(
        "deployment.environment.name", ambiente,
        "cloud.region", region);
  }
}
```

Resultado: cada métrica sale con `service.name`, `deployment.environment.name` y `cloud.region` como tags comunes.

**Warning de cardinalidad.** Los tags comunes suman cardinalidad. Un tag con muchos valores distintos infla las series y encarece el storage del backend de métricas.

Tags seguros (baja cardinalidad):

- `service.name`, `service.version`, `deployment.environment.name`, `cloud.region`, `cloud.zone`.
- Cualquier valor con dominio acotado y estable (menos de ~50 valores distintos en el ciclo de vida de la app).

Tags peligrosos (alta cardinalidad) que **no** deben ir como `commonTags`:

- `user_id`, `session_id`, `request_id`, `correlation_id`.
- Timestamps (incluso redondeados).
- IDs de entidades de negocio (RUT, número de tarjeta, ID de operación).
- URIs con path params (`/usuarios/123`, `/pagos/abc-456`).

Un tag con 10.000 valores distintos multiplica por 10.000 el storage de cada serie de métrica.

## Casos borde

### El tag `service.name` aparece dos veces

Un consumer declara su propio customizer que agrega `service.name` con otro valor. Micrometer aplica los tags en orden de registro; el último gana. Solución: opt-out del starter o eliminar el customizer duplicado del consumer.

### Métricas sin el tag `service.name`

Verificar:

1. `plataforma.observability.metrics.tag-service-name-enabled` no está en `false`.
2. `spring-boot-starter-actuator` está en el classpath (llega con el starter; solo falta si el build lo excluye).
3. El `MeterRegistry` es el que Boot autoconfigura. Un `MeterRegistry` declarado a mano puede saltearse el customizer si no pasa por el `commonTags(...)` del starter.

### `spring.application.name` cambia en runtime

El valor se lee al arrancar el `MeterRegistryCustomizer`. Un cambio en runtime via config server no se refleja en métricas ya emitidas. Reiniciar el proceso.

### Métricas de OTLP no llevan el tag

`management.otlp.metrics` exporta las métricas del `MeterRegistry`. El tag `service.name` viaja como atributo OTLP. Verificar la config del collector si no aparece en el destino.

### Métricas custom con `Metrics.globalRegistry`

`Metrics.globalRegistry` es un `CompositeMeterRegistry` estático. El customizer del starter aplica al `MeterRegistry` bean gestionado por Spring. Si el consumer usa `Metrics.globalRegistry` directamente sin registrarlo en el composite del bean, las métricas custom salen sin el tag. Usar el `MeterRegistry` inyectado por Spring.

## Enlaces

- [Resource attributes de OpenTelemetry](../configuracion/resource-attributes.md)
- [`@ObservedProcess` y `@ObservedField`](../guias/logging-con-anotaciones.md)
- [Micrometer Observation](../conceptos/micrometer-observation.md)
