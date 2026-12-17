[← Documentación](../README.md)

# Resource attributes de OpenTelemetry

Los resource attributes son metadatos que viajan con toda la telemetría OTel (logs, métricas y trazas). El starter no envuelve las properties de Boot con un namespace propio: los atributos se configuran con el mecanismo estándar de Spring Boot o con las env vars del SDK OTel. El starter solo aporta una derivación automática de `deployment.environment.name` desde el perfil activo.

## Qué son

Un `Resource` de OpenTelemetry identifica al productor de la telemetría. Contiene atributos como el nombre del servicio, la versión, el ambiente y cualquier metadato adicional. El collector y los backends de destino los usan para agrupar, filtrar y correlacionar señales.

Sin resource attributes, un dashboard no puede separar logs del servicio `srv-notificaciones` en `prod` de los del mismo servicio en `qa`.

## Cómo se configuran

| Atributo | Mecanismo | Fallback |
|---|---|---|
| `service.name` | `spring.application.name` (autodetección de Boot) o `OTEL_SERVICE_NAME` | `unknown_service:<pid>` (recomendación del SDK OTel) |
| `deployment.environment.name` | `management.opentelemetry.resource-attributes.deployment.environment.name` o `OTEL_RESOURCE_ATTRIBUTES` | El starter lo deriva del primer perfil de Spring activo (ver abajo) |
| Cualquier otro (`service.version`, `cloud.region`, ...) | `management.opentelemetry.resource-attributes.<clave>` o `OTEL_RESOURCE_ATTRIBUTES` | Sin atributo si no se configura |

## Derivación automática de `deployment.environment.name`

Como los perfiles de Spring son ambientes (`local`, `dev`, `qa`, `prod`), el `OtlpEnvironmentPostProcessor` del starter usa el primer perfil activo como `deployment.environment.name` cuando el consumer no lo definió explícitamente. La derivación entra como property source de mínima prioridad: cualquier valor del consumer (property o env var) gana.

Un servicio que arranca con `SPRING_PROFILES_ACTIVE=qa` y no configura nada exporta `deployment.environment.name=qa` sin esfuerzo. Un proceso sin perfiles activos no recibe el atributo.

## Precedencia de resolución

De mayor a menor prioridad:

1. Env var estándar `OTEL_RESOURCE_ATTRIBUTES`. El SDK OTel la lee siempre y sobreescribe cualquier atributo con el mismo nombre.
2. Env var estándar `OTEL_SERVICE_NAME` (solo `service.name`).
3. Property `management.opentelemetry.resource-attributes.*` de Spring Boot definida por el consumer.
4. Derivación del starter: primer perfil activo → `deployment.environment.name`.
5. Autodetección desde Spring Boot: `spring.application.name` pasa a `service.name`.

## Ejemplo mínimo

`application.yml`:

```yaml
spring:
  application:
    name: srv-notificaciones
  profiles:
    active: dev
```

Resultado en el `Resource` OTel:

- `service.name=srv-notificaciones`
- `deployment.environment.name=dev` (derivado del perfil)

## Ejemplo con atributos explícitos

```yaml
spring:
  application:
    name: srv-notificaciones
management:
  opentelemetry:
    resource-attributes:
      service.version: 1.2.3
      cloud.region: us-central1
      service.namespace: integraciones
```

Un consumer con placeholder `@project.version@` filtrado por su build tool puede propagar la versión del artefacto en `service.version`.

## Ejemplo con env var estándar OTel

Infra inyecta la env var en el deploy:

```bash
OTEL_RESOURCE_ATTRIBUTES=deployment.environment.name=prod,cloud.region=us-central1
```

El SDK OTel la lee directamente. Si el consumer también tenía `deployment.environment.name=qa` en su `application.yml`, la env var gana y el resource attribute final es `deployment.environment.name=prod`.

Este mecanismo permite que infra fuerce valores por ambiente sin que cada aplicación tenga que cambiar su `application.yml`.

## Cardinalidad

Los resource attributes viajan con **cada** log, cada punto de métrica y cada span. Un atributo con muchos valores distintos infla el volumen de telemetría.

Atributos seguros (baja cardinalidad):

- `service.name`, `service.version`, `service.namespace`.
- `deployment.environment.name`, `deployment.environment.tier`.
- `cloud.region`, `cloud.zone`, `cloud.provider`.
- `host.name`, `host.type`.

Atributos peligrosos (alta cardinalidad) que **no** deben ir como resource attributes:

- IDs de negocio (`user.id`, `session.id`, `order.id`).
- `request.id`, `correlation.id`.
- Timestamps.
- Cualquier valor que crezca con el tráfico.

Para valores de alta cardinalidad, usar span attributes (viajan solo con el span, no con cada métrica) o log attributes (viajan solo con el log).

## Casos borde

### El resource attribute no aparece en el backend

Verificar:

1. La property está seteada. `curl http://localhost:8080/actuator/env` y buscar `management.opentelemetry.resource-attributes`.
2. El OTel Collector no lo está filtrando. Revisar la config del `processor` en el pipeline del Collector.
3. La clave se usa literal: `cloud.region: us-central1` bajo `resource-attributes` produce `cloud.region=us-central1` en el resource.

### `service.name` aparece como `unknown_service:<pid>`

`spring.application.name` no está definido. Configurarlo:

```yaml
spring:
  application:
    name: srv-notificaciones
```

### `deployment.environment.name` sale con un perfil inesperado

El starter toma el **primer** perfil activo. Con `SPRING_PROFILES_ACTIVE=featureX,qa`, el atributo derivado es `featureX`. Solución: mantener el ambiente como primer perfil, o definir el atributo explícito en `management.opentelemetry.resource-attributes.deployment.environment.name` (siempre gana sobre la derivación).

### La env var `OTEL_RESOURCE_ATTRIBUTES` no aplica

Verificar el formato: pares `clave=valor` separados por coma, sin espacios extra. Ejemplo válido:

```bash
OTEL_RESOURCE_ATTRIBUTES=service.namespace=integraciones,deployment.environment.name=prod
```

### Boot no expone `management.opentelemetry.resource-attributes`

Verificar que la dependencia `micrometer-tracing-bridge-otel` esté en el classpath. Sin ella, Boot no autoconfigura los beans de OTel y la property no se aplica.

## Links relacionados

- [Properties del starter](properties.md) para el detalle de cada property `plataforma.observabilidad.*`.
- [OpenTelemetry (OTLP)](../integracion/otlp.md) para la configuración del appender OTLP y el collector.
- [Tag `service.name` en métricas](../funcionalidades/tag-service-name.md).
