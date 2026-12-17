package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.propagacion.PropagadorCabecerasObservabilidad;
import feign.RequestInterceptor;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * Propagacion de contexto en clientes OpenFeign: las cabeceras del catálogo del catalogo y el trace
 * context W3C.
 *
 * <p><b>Por que el starter inyecta el {@code traceparent} en vez de delegarlo.</b> Spring
 * Cloud OpenFeign solo instrumenta el cliente si esta presente la libreria externa
 * {@code io.github.openfeign:feign-micrometer}. Sin ella la llamada sale sin
 * {@code traceparent}, el servicio destino abre una traza nueva, y en el backend una sola
 * transaccion aparece partida en dos trazas inconexas. El sintoma es especialmente traicionero
 * porque los logs <em>si</em> se ven correlacionados — la cabecera {@code X-CORRELACION-ID}
 * viaja igual — asi que el problema solo se nota al mirar el waterfall.
 *
 * <p>Un starter que promete propagacion de salida no puede depender de que cada consumer
 * recuerde agregar una dependencia extra, asi que la inyeccion se hace aqui con el
 * {@link Propagator} de Micrometer Tracing, que ya viaja con el bridge del starter. Es la
 * parte imprescindible: la continuidad de la traza. Un consumer que ademas quiera el span
 * cliente y las metricas por llamada agrega {@code feign-micrometer} y este interceptor no
 * estorba — respeta las cabeceras que ya vengan puestas.
 */
@AutoConfiguration(after = PropagacionSalidaAutoConfiguration.class)
@ConditionalOnClass(RequestInterceptor.class)
@ConditionalOnProperty(
    prefix = "plataforma.observabilidad.propagacion",
    name = "feign-habilitada",
    havingValue = "true",
    matchIfMissing = true)
public class PropagacionFeignAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean(name = "plataformaObservabilityFeignRequestInterceptor")
  RequestInterceptor plataformaObservabilityFeignRequestInterceptor(
      PropagadorCabecerasObservabilidad propagador,
      ObjectProvider<Tracer> tracerProvider,
      ObjectProvider<Propagator> propagatorProvider) {
    return template -> {
      propagador.propagar(
          (nombre, valor) -> {
            if (!template.headers().containsKey(nombre)) {
              template.header(nombre, valor);
            }
          });
      inyectarTraceContext(template, tracerProvider.getIfAvailable(), propagatorProvider.getIfAvailable());
    };
  }

  /**
   * Inyecta las cabeceras de trace context (con propagacion W3C: {@code traceparent} y
   * {@code tracestate}) del span activo. Sin tracing configurado en el consumer, los
   * providers vienen vacios y el metodo es un no-op.
   */
  private static void inyectarTraceContext(
      feign.RequestTemplate template, Tracer tracer, Propagator propagator) {
    if (tracer == null || propagator == null) {
      return;
    }
    Span actual = tracer.currentSpan();
    if (actual == null) {
      return;
    }
    propagator.inject(
        actual.context(),
        template,
        (destino, nombre, valor) -> {
          if (destino != null && valor != null && !destino.headers().containsKey(nombre)) {
            destino.header(nombre, valor);
          }
        });
  }
}
