package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.PropiedadesCabeceras;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Publica el catalogo de cabeceras que consumen el filtro, los propagadores y el interceptor. */
@AutoConfiguration
@EnableConfigurationProperties(PropiedadesCabeceras.class)
public class CabecerasAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  CatalogoCabeceras catalogoCabeceras(PropiedadesCabeceras propiedades) {
    return new CatalogoCabeceras(propiedades);
  }
}
