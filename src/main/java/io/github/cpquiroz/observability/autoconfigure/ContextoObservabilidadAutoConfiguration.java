package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.contexto.IniciadorContextoObservabilidad;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Registra el punto de entrada de observabilidad para procesos sin capa HTTP ni mensajeria
 * (jobs agendados, triggers, runners). Ver {@link IniciadorContextoObservabilidad}.
 */
@AutoConfiguration(after = CabecerasAutoConfiguration.class)
public class ContextoObservabilidadAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  IniciadorContextoObservabilidad iniciadorContextoObservabilidad(CatalogoCabeceras catalogo) {
    return new IniciadorContextoObservabilidad(catalogo);
  }
}
