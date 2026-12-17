package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.propagacion.PropagadorCabecerasObservabilidad;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Registra el nucleo neutral de propagacion para HTTP y mensajeria. */
@AutoConfiguration(after = CabecerasAutoConfiguration.class)
public class PropagacionSalidaAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  PropagadorCabecerasObservabilidad propagadorCabecerasObservabilidad(
      CatalogoCabeceras catalogo) {
    return new PropagadorCabecerasObservabilidad(catalogo);
  }
}
