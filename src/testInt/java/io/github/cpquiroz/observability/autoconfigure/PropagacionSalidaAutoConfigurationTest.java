package io.github.cpquiroz.observability.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.propagacion.PropagadorCabecerasObservabilidad;
import feign.RequestInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@DisplayName("PropagacionSalidaAutoConfiguration expone el propagador y el interceptor Feign de manera opt-out")
class PropagacionSalidaAutoConfigurationTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  CabecerasAutoConfiguration.class,
                  PropagacionSalidaAutoConfiguration.class,
                  PropagacionFeignAutoConfiguration.class));

  @Test
  @DisplayName("Registra PropagadorCabecerasObservabilidad y un RequestInterceptor de Feign por default")
  void registraPropagadorYRequestInterceptorFeign() {
    runner.run(
        context -> {
          assertThat(context).hasSingleBean(PropagadorCabecerasObservabilidad.class);
          assertThat(context).hasSingleBean(RequestInterceptor.class);
        });
  }

  @Test
  @DisplayName("Omite el RequestInterceptor de Feign cuando feign-habilitada=false pero mantiene el propagador")
  void permiteDeshabilitarFeign() {
    runner
        .withPropertyValues("plataforma.observabilidad.propagacion.feign-habilitada=false")
        .run(
            context -> {
              assertThat(context).hasSingleBean(PropagadorCabecerasObservabilidad.class);
              assertThat(context).doesNotHaveBean(RequestInterceptor.class);
            });
  }
}
