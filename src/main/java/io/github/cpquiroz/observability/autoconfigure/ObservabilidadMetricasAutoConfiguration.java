package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.config.PropiedadesObservabilidadMetricas;
import io.github.cpquiroz.observability.metricas.FiltroCardinalidadMetricas;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.boot.actuate.autoconfigure.metrics.MeterRegistryCustomizer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * Autoconfigura lo transversal de metricas del starter:
 *
 * <ul>
 *   <li>El tag comun {@code service.name} con el valor de {@code spring.application.name},
 *       siguiendo la convencion de resource attributes de OpenTelemetry. Sin el, el filtrado
 *       por servicio en dashboards no funciona. Opt-out con
 *       {@code plataforma.observabilidad.metricas.tag-service-name-habilitado=false}.
 *   <li>El guardrail de cardinalidad ({@link FiltroCardinalidadMetricas}), que remueve tags
 *       cuyo nombre delata un identificador antes de que generen series temporales
 *       ilimitadas.
 *   <li>Un tope opcional de metricas distintas por proceso
 *       ({@code plataforma.observabilidad.metricas.cardinalidad.max-metricas}).
 * </ul>
 *
 * <p>Spring Boot aplica todos los beans {@link MeterFilter} a cada {@code MeterRegistry}
 * autoconfigurado, asi que basta con exponerlos.
 */
@AutoConfiguration
// MeterRegistry llega transitivo via micrometer-tracing-bridge-otel, asi que por si sola no
// prueba que Actuator este presente. MeterRegistryCustomizer vive en
// spring-boot-actuator-autoconfigure: sin ella la creacion del bean fallaria con
// NoClassDefFoundError en consumers que excluyen actuator.
@ConditionalOnClass({MeterRegistry.class, MeterRegistryCustomizer.class})
@EnableConfigurationProperties(PropiedadesObservabilidadMetricas.class)
public class ObservabilidadMetricasAutoConfiguration {

  @Bean
  @ConditionalOnProperty(
      prefix = "plataforma.observabilidad.metricas",
      name = "tag-service-name-habilitado",
      havingValue = "true",
      matchIfMissing = true)
  MeterRegistryCustomizer<MeterRegistry> observabilidadTagServiceNameCustomizer(
      Environment environment) {
    String nombreAplicacion = environment.getProperty("spring.application.name", "unknown");
    return registry -> registry.config().commonTags("service.name", nombreAplicacion);
  }

  @Bean
  FiltroCardinalidadMetricas filtroCardinalidadMetricas(
      PropiedadesObservabilidadMetricas propiedades) {
    PropiedadesObservabilidadMetricas.Cardinalidad config = propiedades.getCardinalidad();
    return new FiltroCardinalidadMetricas(
        FiltroCardinalidadMetricas.Modo.desde(config.getModo()), config.getFragmentosProhibidos());
  }

  /**
   * Tope duro de metricas distintas registradas por el proceso. Es la red de ultimo recurso
   * contra una explosion de series que el filtro por nombre no alcance a detectar: superado el
   * tope, las metricas nuevas se descartan y la memoria del proceso deja de crecer.
   */
  @Bean
  @ConditionalOnProperty(prefix = "plataforma.observabilidad.metricas.cardinalidad", name = "max-metricas")
  MeterFilter topeDeMetricas(PropiedadesObservabilidadMetricas propiedades) {
    int max = propiedades.getCardinalidad().getMaxMetricas();
    return max > 0 ? MeterFilter.maximumAllowableMetrics(max) : MeterFilter.accept();
  }
}
