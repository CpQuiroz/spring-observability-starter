package io.github.cpquiroz.observability.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.web.FiltroContextoObservabilidadHttp;
import io.github.cpquiroz.observability.web.ObservabilidadErrorAttributesCustomizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.error.ErrorAttributes;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@DisplayName("ObservabilidadWebAutoConfiguration registra el filtro de contexto y el ErrorAttributes")
class ObservabilidadPlataformaAutoConfigurationTest {

  private final WebApplicationContextRunner runner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  CabecerasAutoConfiguration.class, ObservabilidadWebAutoConfiguration.class));

  @Test
  @DisplayName("Registra el filtro de contexto con el orden constante de la autoconfiguración")
  @SuppressWarnings("rawtypes")
  void registraFiltroDeContextoConOrdenEsperado() {
    runner.run(
        context -> {
          assertThat(context).hasSingleBean(FiltroContextoObservabilidadHttp.class);
          assertThat(context.getBeansOfType(FilterRegistrationBean.class).values())
              .extracting(FilterRegistrationBean::getOrder)
              .containsExactly(ObservabilidadWebAutoConfiguration.ORDEN_CONTEXTO);
        });
  }

  @Test
  @DisplayName("No registra el filtro de contexto cuando la property contexto-habilitado es false")
  void permiteDeshabilitarElFiltroDeContexto() {
    runner
        .withPropertyValues("plataforma.observabilidad.http.contexto-habilitado=false")
        .run(context -> assertThat(context).doesNotHaveBean(FiltroContextoObservabilidadHttp.class));
  }

  @Test
  @DisplayName("Registra el ErrorAttributes del starter cuando el consumer no declara uno propio")
  void registraErrorAttributesDelStarter() {
    runner.run(
        context ->
            assertThat(context).hasSingleBean(ObservabilidadErrorAttributesCustomizer.class));
  }

  @Test
  @DisplayName("Cede ante un ErrorAttributes declarado por el consumer sin conflicto de beans")
  void cedeAnteErrorAttributesDelConsumer() {
    runner
        .withUserConfiguration(ConfigConErrorAttributesPropio.class)
        .run(
            context -> {
              assertThat(context).doesNotHaveBean(ObservabilidadErrorAttributesCustomizer.class);
              assertThat(context).hasSingleBean(ErrorAttributes.class);
            });
  }

  @Test
  @DisplayName("No registra el ErrorAttributes cuando la property error-attributes-habilitado es false")
  void permiteDeshabilitarErrorAttributes() {
    runner
        .withPropertyValues("plataforma.observabilidad.http.error-attributes-habilitado=false")
        .run(
            context ->
                assertThat(context).doesNotHaveBean(ObservabilidadErrorAttributesCustomizer.class));
  }

  @Configuration(proxyBeanMethods = false)
  static class ConfigConErrorAttributesPropio {

    @Bean
    ErrorAttributes errorAttributesDelConsumer() {
      return new org.springframework.boot.web.servlet.error.DefaultErrorAttributes();
    }
  }
}
