package io.github.cpquiroz.observability.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.contexto.IniciadorContextoObservabilidad;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@DisplayName("ContextoObservabilidadAutoConfiguration publica el iniciador de contexto")
class ContextoObservabilidadAutoConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  CabecerasAutoConfiguration.class,
                  ContextoObservabilidadAutoConfiguration.class));

  @Test
  @DisplayName("Registra el iniciador construido con el catálogo del starter")
  void registraElIniciador() {
    runner.run(
        context -> {
          assertThat(context).hasSingleBean(IniciadorContextoObservabilidad.class);
          assertThat(context.getBean(IniciadorContextoObservabilidad.class)
                  .nombreCabeceraCorrelacion())
              .contains("X-CORRELACION-ID");
        });
  }

  @Test
  @DisplayName("Cede ante un iniciador declarado por el consumer")
  void cedeAnteElBeanDelConsumer() {
    runner
        .withUserConfiguration(ConfigConIniciadorPropio.class)
        .run(
            context -> {
              assertThat(context).hasSingleBean(IniciadorContextoObservabilidad.class);
              assertThat(context.getBean(IniciadorContextoObservabilidad.class))
                  .isSameAs(context.getBean("iniciadorDelConsumer"));
            });
  }

  @Configuration(proxyBeanMethods = false)
  static class ConfigConIniciadorPropio {

    @Bean
    IniciadorContextoObservabilidad iniciadorDelConsumer(CatalogoCabeceras catalogo) {
      return new IniciadorContextoObservabilidad(catalogo);
    }
  }
}
