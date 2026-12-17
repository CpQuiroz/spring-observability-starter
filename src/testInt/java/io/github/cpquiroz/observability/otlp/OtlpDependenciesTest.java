package io.github.cpquiroz.observability.otlp;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.registry.otlp.OtlpMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.metrics.MetricsAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.metrics.export.otlp.OtlpMetricsExportAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.ClassUtils;

@DisplayName("El starter provee en el classpath las dependencias OTLP requeridas para métricas y trazas")
class OtlpDependenciesTest {

  @Test
  @DisplayName("Expone en el classpath el registro OTLP de métricas, el bridge OpenTelemetry y el exporter HTTP de trazas")
  void exponeRegistroMetricasBridgeTrazasYExportadorOtlp() {
    ClassLoader classLoader = getClass().getClassLoader();

    assertThat(ClassUtils.isPresent("io.micrometer.registry.otlp.OtlpMeterRegistry", classLoader))
        .isTrue();
    assertThat(ClassUtils.isPresent("io.micrometer.tracing.otel.bridge.OtelTracer", classLoader))
        .isTrue();
    assertThat(
            ClassUtils.isPresent(
                "io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter", classLoader))
        .isTrue();
  }

  @Test
  @DisplayName("Spring Boot autoconfigura un OtlpMeterRegistry al activar la exportación OTLP de métricas")
  void springBootAutoconfiguraElRegistroOtlpDeMetricas() {
    new ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                MetricsAutoConfiguration.class,
                CompositeMeterRegistryAutoConfiguration.class,
                OtlpMetricsExportAutoConfiguration.class))
        .withPropertyValues(
            "management.otlp.metrics.export.enabled=true",
            "management.otlp.metrics.export.url=http://127.0.0.1:4318/v1/metrics",
            "management.otlp.metrics.export.step=1h")
        .run(context -> assertThat(context).hasSingleBean(OtlpMeterRegistry.class));
  }
}
