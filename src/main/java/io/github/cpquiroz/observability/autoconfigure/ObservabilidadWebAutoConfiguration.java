package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.config.PropiedadesObservabilidadHttp;
import io.github.cpquiroz.observability.web.FiltroContextoObservabilidadHttp;
import io.github.cpquiroz.observability.web.ObservabilidadErrorAttributesCustomizer;
import jakarta.servlet.Filter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.web.servlet.error.ErrorMvcAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.error.ErrorAttributes;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * Autoconfigura el filtro HTTP que traslada las cabeceras del catalogo al MDC y el
 * {@code ErrorAttributes} que enriquece las respuestas de error con la correlacion.
 *
 * <p>Este starter no valida contratos HTTP ni rechaza requests: esa responsabilidad pertenece al
 * gateway (Apigee) o a la aplicacion. La capa de observabilidad observa.
 */
@AutoConfiguration(
    after = CabecerasAutoConfiguration.class,
    before = ErrorMvcAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(Filter.class)
@EnableConfigurationProperties(PropiedadesObservabilidadHttp.class)
public class ObservabilidadWebAutoConfiguration {

  // El filtro de contexto va lo mas temprano posible: escribe la correlacion al MDC (y la
  // genera si no viene) para que todo el resto del pipeline loguee correlacionado.
  static final int ORDEN_CONTEXTO = Ordered.HIGHEST_PRECEDENCE + 1;

  @Bean
  @ConditionalOnMissingBean(FiltroContextoObservabilidadHttp.class)
  @ConditionalOnProperty(
      prefix = "plataforma.observabilidad.http",
      name = "contexto-habilitado",
      havingValue = "true",
      matchIfMissing = true)
  FiltroContextoObservabilidadHttp filtroContextoObservabilidadHttp(
      CatalogoCabeceras catalogo, PropiedadesObservabilidadHttp propiedades) {
    return new FiltroContextoObservabilidadHttp(catalogo, propiedades.getRutasExcluidas());
  }

  @Bean
  @ConditionalOnProperty(
      prefix = "plataforma.observabilidad.http",
      name = "contexto-habilitado",
      havingValue = "true",
      matchIfMissing = true)
  FilterRegistrationBean<FiltroContextoObservabilidadHttp> registroContexto(
      FiltroContextoObservabilidadHttp filtro) {
    FilterRegistrationBean<FiltroContextoObservabilidadHttp> registro =
        new FilterRegistrationBean<>(filtro);
    registro.setOrder(ORDEN_CONTEXTO);
    registro.addUrlPatterns("/*");
    return registro;
  }

  /**
   * Reemplaza el {@code DefaultErrorAttributes} de Boot con uno que agrega traceId, spanId y
   * cabeceras propagables al mapa de error attributes.
   *
   * <p>Con {@code @ConditionalOnMissingBean(ErrorAttributes.class)} un consumer que declara su
   * propio {@code ErrorAttributes} gana sin conflicto, y como este autoconfig corre antes que
   * {@code ErrorMvcAutoConfiguration}, Boot detecta el bean del starter y no registra el suyo.
   */
  @Bean
  @ConditionalOnMissingBean(ErrorAttributes.class)
  @ConditionalOnProperty(
      prefix = "plataforma.observabilidad.http",
      name = "error-attributes-habilitado",
      havingValue = "true",
      matchIfMissing = true)
  ObservabilidadErrorAttributesCustomizer observabilidadErrorAttributesCustomizer(
      CatalogoCabeceras catalogo) {
    return new ObservabilidadErrorAttributesCustomizer(catalogo);
  }
}
