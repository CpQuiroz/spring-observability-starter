package io.github.cpquiroz.observability.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.metrics.MeterRegistryCustomizer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@DisplayName("ObservabilidadMetricasAutoConfiguration agrega el tag service.name a todas las metricas")
class ObservabilidadMetricasAutoConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(ObservabilidadMetricasAutoConfiguration.class))
          .withUserConfiguration(SimpleRegistryConfig.class);

  @Test
  @DisplayName("Aplica el tag service.name con el valor de spring.application.name")
  @SuppressWarnings({"unchecked", "rawtypes"})
  void aplicaTagServiceNameConNombreDelServicio() {
    runner
        .withPropertyValues("spring.application.name=srv-observabilidad-test")
        .run(
            context -> {
              MeterRegistry registry = context.getBean(MeterRegistry.class);
              MeterRegistryCustomizer customizer = context.getBean(MeterRegistryCustomizer.class);
              customizer.customize(registry);
              registry.counter("test.contador").increment();
              assertThat(registry.find("test.contador").tag("service.name", "srv-observabilidad-test").counter())
                  .isNotNull();
            });
  }

  @Test
  @DisplayName("Aplica el tag service.name con valor 'unknown' si spring.application.name no esta definido")
  @SuppressWarnings({"unchecked", "rawtypes"})
  void usaUnknownCuandoNoHayNombreDeAplicacion() {
    runner.run(
        context -> {
          MeterRegistry registry = context.getBean(MeterRegistry.class);
          MeterRegistryCustomizer customizer = context.getBean(MeterRegistryCustomizer.class);
          customizer.customize(registry);
          registry.counter("test.contador").increment();
          assertThat(registry.find("test.contador").tag("service.name", "unknown").counter())
              .isNotNull();
        });
  }

  @Test
  @DisplayName("No registra el customizer cuando la property tag-service-name-habilitado es false")
  void permiteDeshabilitarElCustomizer() {
    runner
        .withPropertyValues("plataforma.observabilidad.metricas.tag-service-name-habilitado=false")
        .run(context -> assertThat(context).doesNotHaveBean(MeterRegistryCustomizer.class));
  }

  @Configuration
  static class SimpleRegistryConfig {
    @Bean
    MeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }
  }
}
