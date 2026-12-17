package io.github.cpquiroz.observability.otlp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/**
 * Verifica los defaults de safety del pipeline OTLP y la derivacion de
 * {@code deployment.environment.name} desde el perfil activo. El starter no envuelve properties
 * de Boot: los resource attributes se configuran con {@code management.opentelemetry.*} o las
 * env vars estandar del SDK OTel.
 */
@DisplayName("OtlpEnvironmentPostProcessor aplica defaults de safety y deriva el ambiente del perfil")
class OtlpEnvironmentPostProcessorTest {

  private static final String PROP_DEPLOYMENT =
      "management.opentelemetry.resource-attributes.deployment.environment.name";

  @Test
  @DisplayName("Deriva deployment.environment.name del perfil de Spring activo")
  void derivaDeploymentEnvironmentDelPerfilActivo() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run("--spring.main.web-application-type=none", "--spring.profiles.active=qa")) {
      assertThat(ctx.getEnvironment().getProperty(PROP_DEPLOYMENT)).isEqualTo("qa");
    }
  }

  @Test
  @DisplayName("No define deployment.environment.name cuando no hay perfiles activos")
  void noDerivaAmbienteSinPerfilesActivos() {
    // El perfil se anula explicitamente: la task testInt del plugin corre con
    // spring.profiles.active=testInt, que de otro modo se heredaria aqui.
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run("--spring.main.web-application-type=none", "--spring.profiles.active=")) {
      assertThat(ctx.getEnvironment().getProperty(PROP_DEPLOYMENT)).isNull();
    }
  }

  @Test
  @DisplayName("Respeta el deployment.environment.name que el consumer define explícitamente")
  void consumerExplicitoGanaSobreLaDerivacion() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run(
                "--spring.main.web-application-type=none",
                "--spring.profiles.active=qa",
                "--" + PROP_DEPLOYMENT + "=produccion-dr")) {
      assertThat(ctx.getEnvironment().getProperty(PROP_DEPLOYMENT)).isEqualTo("produccion-dr");
    }
  }

  @Test
  @DisplayName("Aplica default 1.0 para sampling.probability cuando el consumer no lo setea")
  void defaultSamplingProbability() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run("--spring.main.web-application-type=none", "--spring.profiles.active=local")) {
      Environment env = ctx.getEnvironment();
      assertThat(env.getProperty("management.tracing.sampling.probability")).isEqualTo("1.0");
    }
  }

  @Test
  @DisplayName("Aplica default w3c para propagation.type cuando el consumer no lo setea")
  void defaultPropagationType() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run("--spring.main.web-application-type=none", "--spring.profiles.active=local")) {
      Environment env = ctx.getEnvironment();
      assertThat(env.getProperty("management.tracing.propagation.type")).isEqualTo("w3c");
    }
  }

  @Test
  @DisplayName("Aplica defaults de safety para timeout y compresion del exporter OTLP")
  void defaultsSafetyExporter() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run("--spring.main.web-application-type=none", "--spring.profiles.active=local")) {
      Environment env = ctx.getEnvironment();
      assertThat(env.getProperty("management.otlp.tracing.timeout")).isEqualTo("5s");
      assertThat(env.getProperty("management.otlp.tracing.compression")).isEqualTo("gzip");
      assertThat(env.getProperty("management.otlp.metrics.export.timeout")).isEqualTo("5s");
      assertThat(env.getProperty("management.otlp.logging.timeout")).isEqualTo("5s");
      assertThat(env.getProperty("management.otlp.logging.compression")).isEqualTo("gzip");
    }
  }

  @Test
  @DisplayName("El consumer que setea la property estandar de Boot sobreescribe el default del starter")
  void consumerSobreescribeDefaults() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run(
                "--spring.main.web-application-type=none",
                "--spring.profiles.active=local",
                "--management.tracing.sampling.probability=0.1",
                "--management.otlp.tracing.timeout=10s")) {
      Environment env = ctx.getEnvironment();
      assertThat(env.getProperty("management.tracing.sampling.probability")).isEqualTo("0.1");
      assertThat(env.getProperty("management.otlp.tracing.timeout")).isEqualTo("10s");
    }
  }

  @SpringBootApplication
  static class App {}
}
