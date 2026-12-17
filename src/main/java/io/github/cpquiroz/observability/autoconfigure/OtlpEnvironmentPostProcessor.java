package io.github.cpquiroz.observability.autoconfigure;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Defaults de safety del pipeline OTLP y derivacion automatica de
 * {@code deployment.environment.name} desde el perfil de Spring activo.
 *
 * <p>El starter no envuelve properties de Boot: los resource attributes se configuran con el
 * mecanismo estandar ({@code management.opentelemetry.resource-attributes.*}) o con las env vars
 * del SDK OTel ({@code OTEL_RESOURCE_ATTRIBUTES}, {@code OTEL_SERVICE_NAME}), que tienen
 * prioridad porque el SDK las lee directamente.
 *
 * <p>Como los perfiles de Spring son ambientes ({@code local}, {@code dev}, {@code qa},
 * {@code prod}), el primer perfil activo se usa como {@code deployment.environment.name} cuando
 * el consumer no lo definio explicitamente. Todo lo que agrega este post processor entra como
 * property source de minima prioridad: cualquier valor del consumer gana.
 *
 * <p>Se registra via {@code spring.factories} para correr antes de la creacion de los beans de
 * OpenTelemetry.
 */
public class OtlpEnvironmentPostProcessor implements EnvironmentPostProcessor {

  private static final String NOMBRE_FUENTE = "plataforma-observabilidad-otlp-defaults";
  private static final String PROP_DEPLOYMENT_ENVIRONMENT =
      "management.opentelemetry.resource-attributes.deployment.environment.name";

  @Override
  public void postProcessEnvironment(
      ConfigurableEnvironment environment, SpringApplication application) {
    Map<String, Object> propiedades = new HashMap<>(defaultsDeSamplingYTracing());

    String[] perfilesActivos = environment.getActiveProfiles();
    if (perfilesActivos.length > 0 && !environment.containsProperty(PROP_DEPLOYMENT_ENVIRONMENT)) {
      propiedades.put(PROP_DEPLOYMENT_ENVIRONMENT, perfilesActivos[0]);
    }

    environment.getPropertySources().addLast(new MapPropertySource(NOMBRE_FUENTE, propiedades));
  }

  /**
   * Defaults de sampling, propagacion de trazas y safety del exporter OTLP.
   *
   * <ul>
   *   <li>Sampling probability {@code 1.0} con parent-based sampler equivale a
   *       {@code parentbased_always_on}: si viene un trace context entrante, respeta la
   *       decision del parent; si no, samplea todo.
   *   <li>Propagacion W3C es el estandar de OpenTelemetry para {@code traceparent}.
   *   <li>Timeouts cortos del exporter evitan que un Collector lento acumule batches.
   *   <li>Compresion {@code gzip} reduce ancho de banda al Collector.
   * </ul>
   *
   * <p>El {@code BatchLogRecordProcessor} y {@code BatchSpanProcessor} del SDK OpenTelemetry
   * corren en threads propios. El productor del log/span solo hace {@code offer} a una queue
   * interna. Si la queue satura, el SDK descarta silenciosamente (comportamiento default,
   * seguro). El hilo de negocio nunca bloquea por I/O del exporter.
   */
  private static Map<String, Object> defaultsDeSamplingYTracing() {
    Map<String, Object> defaults = new HashMap<>();
    defaults.put("management.tracing.sampling.probability", "1.0");
    defaults.put("management.tracing.propagation.type", "w3c");
    defaults.put("management.otlp.tracing.timeout", "5s");
    defaults.put("management.otlp.tracing.compression", "gzip");
    defaults.put("management.otlp.metrics.export.timeout", "5s");
    defaults.put("management.otlp.logging.timeout", "5s");
    defaults.put("management.otlp.logging.compression", "gzip");
    return defaults;
  }
}
