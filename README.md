# platform-observability-starter

Spring Boot starter que estandariza la observabilidad transversal de los servicios de una plataforma de integraciones. Emite consola humana para `kubectl logs` y telemetría OpenTelemetry via OTLP al Collector configurado.

## Documentos

- **[ejemplo/README.md](ejemplo/README.md)** — ejemplo ejecutable: dos servicios que se llaman entre sí, instrumentados, y un visor donde se ven en vivo la traza, los logs y las métricas de esa llamada. La forma más rápida de entender qué hace el starter.
- **[docs/README.md](docs/README.md)** — wiki de consumers. Referencia detallada por tema (conceptos, configuración, funcionalidades, integración, operación). Aquí vive todo lo explicado a fondo con ejemplos, casos borde y diagramas.
- **[USAGE.md](USAGE.md)** — tutorial paso a paso para agregar el starter a un servicio nuevo, con una aplicación imaginaria de referencia. Empezar aquí si el servicio todavía no usa este starter.
- **README.md** (este documento) — abreboca, quick reference y sección de mantenimiento del starter.

## Por qué existe

Cada servicio de integraciones enfrenta el mismo conjunto de decisiones técnicas: qué campo lleva la correlación, cómo se propaga entre llamadas, en qué formato se emiten los logs, cómo medir la duración de un caso de uso, cómo pasar el contexto entre hilos.

Sin una convención común, cada equipo resuelve estos temas de forma distinta. El resultado son logs incompatibles, correlación rota entre servicios y observabilidad imposible de consumir de forma central.

Este starter concentra esas decisiones en un solo lugar. Define un catálogo de cabeceras configurable, un aspecto para instrumentar métodos de negocio, un filtro HTTP que abre y cierra el MDC, un interceptor OpenFeign que propaga el contexto entre servicios y un pipeline OTLP con defaults conservadores.

El objetivo es que un servicio nuevo obtenga observabilidad correcta con dos líneas de configuración, y que un servicio existente pueda ampliar o ajustar el contrato de cabeceras sin tocar código del starter.

## Qué provee

- **Catálogo de cabeceras** configurable por properties (`X-CORRELACION-ID`, `X-ID-EVENTO` + adicionales del consumer). Ver [Cabeceras HTTP y catálogo](docs/funcionalidades/cabeceras-http.md).
- **`@ObservedProcess` y `@ObservedField`** — anotaciones para instrumentar métodos de negocio con SpEL sobre los argumentos. Ver [`@ObservedProcess`](docs/funcionalidades/observed-process.md).
- **Filtros HTTP** — traslado de cabeceras al MDC, validación con rechazo `400 problem+json`, error attributes enriquecidos con `traceId`/`spanId`. Ver [Cabeceras HTTP](docs/funcionalidades/cabeceras-http.md) y [Error attributes](docs/funcionalidades/error-attributes.md).
- **Propagación de salida** — interceptor OpenFeign, propagador de mensajería, restauración de MDC en `@Async`. Ver [Propagación de salida](docs/funcionalidades/propagacion-salida.md).
- **Pipeline OTLP** — exportación de logs, métricas y trazas por OTLP al OpenTelemetry Collector, con sampling parent-based y defaults de safety. Es el único canal de telemetría: la aplicación no habla con backends directamente ni necesita IAM de Logging/Monitoring/Trace. Ver [OpenTelemetry (OTLP)](docs/integracion/otlp.md) y [Perfiles de Logback](docs/configuracion/perfiles-logback.md).
- **Masking de PII en origen** — bundles pre-hechos (RUT, teléfono, email, tarjeta), anotación `@PII` y máscaras por cabecera del catálogo. Ver [Masking de PII](docs/funcionalidades/masking-pii.md).
- **Tag `service.name` en métricas** — filtrado por servicio en dashboards. Ver [Tag `service.name`](docs/funcionalidades/tag-service-name.md).
- **Resource attributes de OpenTelemetry** — properties estándar de Boot (`management.opentelemetry.resource-attributes.*`) más derivación automática de `deployment.environment.name` desde el perfil activo. Ver [Resource attributes](docs/configuracion/resource-attributes.md).

Para liveness/readiness se usan las probes nativas de Actuator (`management.endpoint.health.probes.enabled=true` → `/actuator/health/liveness` y `/actuator/health/readiness`); el starter no expone endpoints de salud propios.

## Requisitos

- Java 21.
- Spring Boot 3.5.x.
- Micrometer 1.13+ y OpenTelemetry para métricas y trazas.

## Instalación

### Con Gradle

El starter funciona en cualquier proyecto Gradle con Boot 3.5.x y el BOM de Spring Boot aplicado.

```groovy
plugins {
    id 'java'
    id 'org.springframework.boot' version '3.5.7'
    id 'io.spring.dependency-management' version '1.1.6'
}

// Obligatorio: alinea OpenTelemetry con la versión que espera el
// appender de logs del starter. Ver el aviso de abajo.
ext['opentelemetry.version'] = '1.55.0'

dependencies {
    implementation 'io.github.cpquiroz:platform-observability-starter:1.0.0-SNAPSHOT'
    implementation 'org.springframework.boot:spring-boot-starter-web'          // servicios HTTP
    implementation 'org.springframework.cloud:spring-cloud-starter-openfeign'  // clientes Feign
}
```

Los exportadores OpenTelemetry (`micrometer-registry-otlp`, `opentelemetry-exporter-otlp`, `opentelemetry-logback-appender`) llegan como dependencias `runtimeOnly`. Cargan por SPI cuando están en el classpath.

**Por qué el `ext['opentelemetry.version']`.** El appender de logs es un artefacto de instrumentación atado a una versión concreta del API de OpenTelemetry, y arrastra además el `api-incubator` en su línea alpha. El BOM de Spring Boot gestiona el `api` y el `sdk` pero no el incubator, así que sin el override conviven un incubator nuevo con un sdk más antiguo: el incubator declara métodos que el sdk no implementa y el proceso falla con `AbstractMethodError` al emitir el primer log de error — en runtime, no al compilar.

Para un walkthrough completo desde cero con una aplicación imaginaria, ver **[USAGE.md](USAGE.md)**.

## Configuración mínima

```yaml
spring:
  application.name: srv-notificaciones
  task.execution.simple.context-propagation: true

management:
  otlp:
    tracing.endpoint: ${OTLP_TRACING_ENDPOINT:http://localhost:4318/v1/traces}
    metrics.export.url: ${OTLP_METRICS_ENDPOINT:http://localhost:4318/v1/metrics}
    logging.endpoint: ${OTLP_LOGS_ENDPOINT:http://localhost:4318/v1/logs}
  opentelemetry:
    resource-attributes:
      service.version: ${SERVICE_VERSION:1.0.0}
```

`deployment.environment.name` se deriva automáticamente del perfil de Spring activo (`local`, `dev`, `qa`, `prod`); solo hay que definirlo explícitamente si el ambiente no coincide con el perfil. Las env vars estándar del SDK (`OTEL_RESOURCE_ATTRIBUTES`, `OTEL_SERVICE_NAME`) también funcionan y tienen prioridad.

La property `spring.task.execution.simple.context-propagation` habilita la restauración del MDC en el executor de `@Async`. El stack objetivo es bloqueante (servlet + virtual threads + OpenFeign): el starter no soporta ni documenta pipelines reactivos.

El starter aplica defaults sensatos para el pipeline OTLP (sampling `1.0` parent-based, timeouts `5s`, compresión gzip). Ver [OpenTelemetry (OTLP)](docs/integracion/otlp.md).

## Quick start

Un servicio nuevo con este starter necesita tres cosas:

1. **La dependencia** (ver [Instalación](#instalación)).
2. **La configuración mínima** (ver arriba).
3. **Anotar un método de negocio** con `@ObservedProcess`:

```java
@Service
public class EnviarNotificacion {

    @ObservedProcess(
        operacion = "ENVIAR_NOTIFICACION",
        idEvento = "NOTIFICACION_ENVIADA",
        fields = {
            @ObservedField(name = "destinatario", expression = "#request.destinatario"),
            @ObservedField(name = "asunto", expression = "#request.asunto")
        })
    public NotificacionEnviada ejecutar(EnviarNotificacionRequest request) {
        // ...
    }
}
```

Con eso, cada request al método:

- Emite `observed-process-start`, `observed-process-end` (o `observed-process-error`) con `traceId`, `spanId`, `X-CORRELACION-ID`, `durationMs` y los campos declarados.
- Registra una métrica Micrometer `plataforma.observed.process`.
- Produce una span OpenTelemetry exportada por OTLP.

Para el tutorial completo con la aplicación `srv-notificaciones`, ver [USAGE.md](USAGE.md).

## Explorar más

Toda la documentación detallada vive en la wiki (`docs/`). Los puntos de entrada:

- [Wiki (índice completo)](docs/README.md).
- [Guía de instrumentación](docs/conceptos/guia-de-instrumentacion.md) — qué señal usar para qué pregunta y cómo hacerlo con el starter.
- [Ejemplo ejecutable](ejemplo/README.md) — dos servicios instrumentados y un visor en vivo. `cd ejemplo && gradle levantarEjemplo`.
- [Perfiles de Logback](docs/configuracion/perfiles-logback.md) — `local` vs ambientes desplegados, y cómo apagar señales con las properties de Boot.
- [Properties](docs/configuracion/properties.md) — referencia exhaustiva del namespace `plataforma.observabilidad.*`.
- [Resource attributes de OpenTelemetry](docs/configuracion/resource-attributes.md).
- [Métricas y trazas custom](docs/funcionalidades/metricas-y-trazas-custom.md) — contadores de negocio y spans propios con Micrometer.
- [OpenTelemetry (OTLP)](docs/integracion/otlp.md).
- [Kubernetes](docs/integracion/kubernetes.md).
- [Troubleshooting](docs/operacion/troubleshooting.md) — casos comunes y cómo diagnosticarlos.

## API pública

Todos los tipos viven bajo `io.github.cpquiroz.observability`:

| Paquete | Tipos |
|---|---|
| — | `CampoObservabilidad` (constantes `CORRELACION_ID`, `ID_EVENTO`) |
| `cabeceras` | `PropiedadesCabeceras`, `DefinicionCabecera`, `CatalogoCabeceras` |
| `contexto` | `ContextoObservabilidad` (utilidad estática), `AlcanceObservabilidad`, `IniciadorContextoObservabilidad` |
| `aop` | `@ObservedProcess`, `@ObservedField`, `ObservedFieldScope`, `ToggleLog`, `PoliticaCamposObservabilidad`, `AspectoProcesoObservado`, `HandlerLogsProcesoObservado`, `ContextoProcesoObservado`, `ValidadorProcesosObservados` |
| `mascara` | `@PII`, `ValorSensible`, `MotorMascara`, `BundleMascara` |
| `web` | `FiltroContextoObservabilidadHttp`, `ObservabilidadErrorAttributesCustomizer` |
| `propagacion` | `PropagadorPlataformaTextMap`, `PropagadorMensajeriaObservabilidad`, `PropagadorCabecerasObservabilidad` |
| `config` | `PropiedadesObservabilidadHttp`, `PropiedadesAspectoObservabilidad`, `PropiedadesObservabilidadMetricas` |

### Extension points

- **`PoliticaCamposObservabilidad`** — un bean del consumer reemplaza la política default de nombres restringidos en `@ObservedField`.
- **`ObservationHandler<ContextoProcesoObservado>`** adicionales — Boot los registra automáticamente en el `ObservationRegistry`. Un handler propio recibe los mismos eventos que `HandlerLogsProcesoObservado` y puede agregar comportamiento.
- **Bean `FiltroContextoObservabilidadHttp`** custom — reemplaza el default del starter.
- **Bean `ErrorAttributes`** propio — el starter cede automáticamente (`@ConditionalOnMissingBean`) y no registra el `ObservabilidadErrorAttributesCustomizer`.

## Compilación y publicación

```bash
gradle clean test
gradle publishToMavenLocal
```

## Mantenimiento del starter

Guía para maintainers del propio starter (no para consumers). Cubre las extensiones más frecuentes.

### Regla de scope

Cualquier extensión futura debe caer dentro del scope de observabilidad: logs estructurados, propagación de contexto (MDC, trace, cabeceras), métricas, trazas, catálogo de cabeceras, integración con OpenTelemetry o Micrometer.

Features fuera de ese scope pertenecen a otras librerías del ecosistema. Ejemplos concretos que **no** van aquí:

- Autenticación, autorización, gestión de tokens.
- Configuración de datasource, JPA, connection pool.
- Cliente HTTP genérico, retry policies, circuit breaker.
- Formato de respuestas de error de negocio (mapeo de excepciones a status codes, shape de ProblemDetail custom).
- Utilidades de dominio (validaciones, mappers, helpers de fecha).

Una librería transversal que acumula todas esas responsabilidades se vuelve imposible de mantener. Este starter existe para no repetir ese ciclo.

Nuevas cabeceras específicas de una aplicación no deben agregarse como código del starter — se declaran en `plataforma.observabilidad.cabeceras.adicionales` desde el `application.yaml` del consumer.

### Agregar una nueva propiedad de configuración

1. Editar el `@ConfigurationProperties` correspondiente (`PropiedadesCabeceras`, `PropiedadesObservabilidadHttp`, `PropiedadesAspectoObservabilidad`, `PropiedadesObservabilidadMetricas`). Agregar el field con default y su par getter/setter.
2. Agregar una entrada en `src/main/resources/META-INF/additional-spring-configuration-metadata.json` con nombre, tipo, descripción y default. Esta entrada habilita autocompletado en IntelliJ.
3. Consumir la nueva propiedad desde el bean que corresponda.
4. Cubrir el default y el override en un test del autoconfig relevante.
5. Documentar la propiedad en `docs/configuracion/properties.md`.

### Agregar un nuevo componente que consuma el catálogo

Ejemplo: un `KafkaRecordInterceptor` que agregue cabeceras propagables a cada mensaje Kafka.

1. Crear la clase en `src/main/java/io/github/cpquiroz/observability/propagacion/` o el paquete que corresponda al protocolo.
2. Recibir `CatalogoCabeceras` por constructor. Iterar sobre `catalogo.propagables()` para saber qué cabeceras agregar. Leer el valor del MDC actual con `ContextoObservabilidad.actual()`.
3. Crear un autoconfig nuevo o extender uno existente con `@Bean @ConditionalOnClass(...)`. Marcar con `@ConditionalOnProperty` para permitir opt-out.
4. Agregar el autoconfig a `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`.
5. Agregar un test que verifique el registro condicional y la propagación de cabeceras.

### Agregar una nueva cabecera core

Solo aplica si la cabecera es genuinamente común a todo el ecosistema. Una cabecera específica de una aplicación debe ir en `adicionales` del consumer.

1. Agregar una nueva clase interna en `PropiedadesCabeceras` con los mismos fields que `Correlacion` o `Evento`.
2. Agregar el field, getter y setter en `PropiedadesCabeceras`.
3. Registrarla en el constructor de `CatalogoCabeceras`, respetando el flag `habilitada`.
4. Agregar la constante en `CampoObservabilidad` si el nombre es estable.
5. Cubrir el default en `CatalogoCabecerasTest`.
6. Documentar en `docs/funcionalidades/cabeceras-http.md`.
7. **Este cambio altera el comportamiento observable de todos los consumers** (la cabecera nueva entra al MDC y, si es propagable, a las llamadas salientes). Ver la sección "Cambios que rompen consumers".

### Cambiar el default de una cabecera core

Cambiar el `patron` puede invalidar valores que antes pasaban (el valor se descarta en silencio y deja de aparecer en el MDC). Cambiar `propagar` o la máscara altera qué viaja a otros servicios.

Procedimiento seguro:

1. Anunciar el cambio con anticipación en el canal de la plataforma.
2. Publicar una versión intermedia que emita un `WARN` cuando la cabecera no viene, sin cambiar el default.
3. Después de un ciclo de release, cambiar el default y bumpear la versión mayor del starter.

### Agregar un `ObservationHandler` propio

El aspecto `AspectoProcesoObservado` produce `Observation`s con `ContextoProcesoObservado`. `HandlerLogsProcesoObservado` es el handler default que emite los logs. Un handler adicional puede agregar comportamiento sin reemplazar el default.

1. Crear una clase que implemente `ObservationHandler<ContextoProcesoObservado>` (tipado) o `ObservationHandler<Observation.Context>` (genérico).
2. Exponerla como `@Bean`. El `ObservationAutoConfiguration` de Boot la registra en el `ObservationRegistry` automáticamente.
3. Si el handler solo debe recibir observations del aspect, chequear que `context.getName().equals(HandlerLogsProcesoObservado.NOMBRE_OBSERVATION)` además del type check.

### Agregar un nuevo autoconfig

1. Crear la clase en `src/main/java/io/github/cpquiroz/observability/autoconfigure/`. Usar `@AutoConfiguration` (nunca `@Configuration` a secas — Boot 3 exige el primero para el classpath scanning).
2. Usar `@ConditionalOnClass` para clases opcionales del classpath y `@ConditionalOnProperty` para el opt-in del consumer.
3. Si depende de un bean de otro autoconfig, marcar `@AutoConfiguration(after = OtroAutoConfiguration.class)`.
4. Agregar la clase al archivo `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` en el orden correcto.
5. Agregar un test que use `ApplicationContextRunner` para verificar registro y opt-out.

### Cambios que rompen consumers

Un cambio breaking en la API pública requiere:

- Anuncio previo en las release notes de la versión anterior.
- Nota en el `CHANGELOG.md` con el diff antes/después y el motivo.
- Bump de versión mayor.

Cosas que cuentan como breaking:

- Renombrar o eliminar un tipo de la API pública (paquetes `cabeceras`, `aop`, `contexto`, `propagacion`, `web`).
- Cambiar la firma de un método público.
- Cambiar el default de una property de forma que altera el comportamiento observable.
- Eliminar o renombrar una property de `application.yaml`.
- Cambiar el nombre de una clase referenciada en `AutoConfiguration.imports`.

Cosas que **no** cuentan como breaking:

- Agregar una property nueva con default seguro.
- Agregar un método nuevo a un tipo público.
- Cambios internos (helpers, refactors de tests, mejoras de logs).

### Publicar una nueva versión

1. Actualizar `gradle.properties` con la nueva versión (`version=1.1.0-SNAPSHOT` durante desarrollo, `1.1.0` para release).
2. Correr `gradle clean test` y verificar 100% verde.
3. Actualizar `README.md`, `USAGE.md` y la wiki si la versión cambia el contrato público.
4. `gradle publishToMavenLocal` para validar el artefacto localmente.
5. Comitear con un mensaje `release: v1.1.0` que resume los cambios.
6. Publicar en el repositorio Maven que corresponda (fuera del alcance de este documento).

### Debug de tests

- Los tests que usan `@ObservedProcess` requieren `@EnableAspectJAutoProxy(proxyTargetClass = true)` en la config del test. `AspectoProcesoObservadoTest` es el ejemplo canónico.
- Los tests que capturan logs del aspect deben agregar el appender al logger de la **clase interceptada**, no al logger del aspect. `HandlerLogsProcesoObservado` obtiene el logger de la clase del método via `ContextoProcesoObservado.claseInterceptada()`.
- Los tests con `ObservationRegistry` custom deben registrar `HandlerLogsProcesoObservado` manualmente si no cargan `ObservationAutoConfiguration`. Sin `ObservationRegistryPostProcessor`, los handlers beans no se registran automáticamente.
- Los tests de autoconfig usan `ApplicationContextRunner` de Spring Boot Test. Nunca `@SpringBootTest` para verificar autoconfigs — es demasiado pesado y opaco.
- Los tests que tocan `MDC` deben limpiarlo en `@AfterEach` con `MDC.clear()` para no ensuciar tests siguientes.
- Los tests que arrancan `SpringApplication.run()` para inspeccionar Logback deben resetear el `LoggerContext` en `@AfterEach`, sino los appenders del test anterior contaminan el siguiente. Ver `LogbackConfigTest`.

## Créditos

Varios patrones del handler de logs del aspecto `@ObservedProcess` y del sistema de enmascaramiento de campos vienen de la librería open source [logged](https://github.com/darkona/logged) de Javier Letterer. Los patrones aplicados aquí están en el código de `logged` desde la versión `1.6.0`. La versión actual publicada en Maven Central bajo licencia Apache 2.0 es `io.github.darkona:logged:1.7.0`:

- **Semántica de eventos por operación.** Los toggles tri-estado `logStart`/`logEnd`/`logError` y la promoción a WARN por umbral de duración (`warnSobreMs`) replican los controles `onCall`/`onReturn`/`onException` y `warnIfOverMs` de `logged` sobre el chasis de la Observation API.
- **Logger desde la clase interceptada.** Cada evento se emite con `LoggerFactory.getLogger(context.claseInterceptada())` en vez de un logger propio del handler. El log aparece bajo el logger de la clase de negocio real, no bajo el logger del starter.
- **Filtrado del stack para el origen real de excepciones.** Cuando el aspecto captura y re-lanza una excepción, el handler camina el stack y salta prefijos de JDK, Spring, AspectJ y del propio starter — el primer frame que sobrevive es código de aplicación y se reporta como origen.
- **Aislamiento de fallos de la instrumentación.** Cada fase del handler y del aspecto va dentro de un `try/catch` defensivo. Un problema en la resolución de campos, en el formateo de tokens o en la escritura del log nunca puede romper el método de negocio observado.
- **Enmascaramiento por patrones globales.** El guardrail de PII aplica una lista configurable de regex sobre cada valor resuelto por `@ObservedField`, independientemente del nombre del campo.
