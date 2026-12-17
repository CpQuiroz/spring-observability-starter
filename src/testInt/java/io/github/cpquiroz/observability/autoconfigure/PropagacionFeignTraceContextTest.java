package io.github.cpquiroz.observability.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.cpquiroz.observability.CampoObservabilidad;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * El interceptor Feign del starter tiene que propagar dos cosas distintas: las cabeceras del
 * catalogo y el trace context W3C.
 *
 * <p>La segunda es la que se olvida: Spring Cloud OpenFeign solo instrumenta el cliente si
 * esta la libreria externa {@code feign-micrometer}, y sin ella la traza se parte en dos
 * mientras los logs siguen viendose correlacionados — un sintoma que solo se nota mirando el
 * waterfall. Por eso el starter lo hace por su cuenta.
 */
@DisplayName("El interceptor Feign propaga las cabeceras del catálogo y el trace context")
class PropagacionFeignTraceContextTest {

  private static final String CORRELACION = "CORR-550e8400-e29b-41d4-a716-446655440000";

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  CabecerasAutoConfiguration.class,
                  PropagacionSalidaAutoConfiguration.class,
                  PropagacionFeignAutoConfiguration.class));

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Inyecta el traceparent del span activo para que la traza cruce al servicio destino")
  void inyectaElTraceContextDelSpanActivo() {
    runner
        .withUserConfiguration(ConfigConTracing.class)
        .run(
            context -> {
              MDC.put(CampoObservabilidad.CORRELACION_ID, CORRELACION);
              RequestTemplate template = new RequestTemplate();

              context.getBean(RequestInterceptor.class).apply(template);

              assertThat(template.headers())
                  .as("la correlacion de negocio viaja")
                  .containsKey(CampoObservabilidad.CORRELACION_ID);
              assertThat(template.headers())
                  .as("el trace context viaja: sin esto el destino abre una traza nueva")
                  .containsKey("traceparent");
              assertThat(template.headers().get("traceparent"))
                  .containsExactly("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
            });
  }

  @Test
  @DisplayName("No falla ni agrega cabeceras de traza cuando el consumer no tiene tracing configurado")
  void sinTracingEsNoOp() {
    runner.run(
        context -> {
          MDC.put(CampoObservabilidad.CORRELACION_ID, CORRELACION);
          RequestTemplate template = new RequestTemplate();

          context.getBean(RequestInterceptor.class).apply(template);

          assertThat(template.headers()).containsKey(CampoObservabilidad.CORRELACION_ID);
          assertThat(template.headers()).doesNotContainKey("traceparent");
        });
  }

  @Test
  @DisplayName("No pisa un traceparent que el consumer ya haya puesto en el template")
  void respetaElTraceparentExistente() {
    runner
        .withUserConfiguration(ConfigConTracing.class)
        .run(
            context -> {
              RequestTemplate template = new RequestTemplate();
              template.header("traceparent", "00-11111111111111111111111111111111-2222222222222222-01");

              context.getBean(RequestInterceptor.class).apply(template);

              assertThat(template.headers().get("traceparent"))
                  .containsExactly("00-11111111111111111111111111111111-2222222222222222-01");
            });
  }

  @Configuration(proxyBeanMethods = false)
  static class ConfigConTracing {

    @Bean
    Tracer tracer() {
      TraceContext contexto = mock(TraceContext.class);
      Span span = mock(Span.class);
      when(span.context()).thenReturn(contexto);
      Tracer tracer = mock(Tracer.class);
      when(tracer.currentSpan()).thenReturn(span);
      return tracer;
    }

    @Bean
    @SuppressWarnings("unchecked")
    Propagator propagator() {
      Propagator propagator = mock(Propagator.class);
      // Emula lo que hace el propagador W3C real: escribir traceparent con el setter recibido.
      org.mockito.Mockito.doAnswer(
              invocacion -> {
                Object carrier = invocacion.getArgument(1);
                Propagator.Setter<Object> setter = invocacion.getArgument(2);
                setter.set(
                    carrier,
                    "traceparent",
                    "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
                return null;
              })
          .when(propagator)
          .inject(any(TraceContext.class), any(), any(Propagator.Setter.class));
      return propagator;
    }
  }
}
