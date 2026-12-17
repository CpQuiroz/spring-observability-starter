package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.propagacion.PropagadorPlataformaTextMap;
import io.github.cpquiroz.observability.propagacion.PropagadorMensajeriaObservabilidad;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.TextMapPropagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * Expone el {@link PropagadorPlataformaTextMap} construido con el catalogo, y una utilidad de mensajeria
 * que compone el catalogo con el propagador de trace context del consumer (o W3C directo como fallback).
 */
@AutoConfiguration(after = CabecerasAutoConfiguration.class)
@ConditionalOnClass(TextMapPropagator.class)
@ConditionalOnProperty(
    prefix = "plataforma.observabilidad.propagacion",
    name = "mensajeria-habilitada",
    havingValue = "true",
    matchIfMissing = true)
public class PropagacionMensajeriaAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  PropagadorPlataformaTextMap propagadorPlataformaTextMap(CatalogoCabeceras catalogo) {
    return new PropagadorPlataformaTextMap(catalogo);
  }

  @Bean
  @ConditionalOnMissingBean
  PropagadorMensajeriaObservabilidad propagadorMensajeriaObservabilidad(
      CatalogoCabeceras catalogo,
      PropagadorPlataformaTextMap propagadorPlataforma,
      ObjectProvider<OpenTelemetry> openTelemetryProvider) {
    TextMapPropagator base =
        openTelemetryProvider.stream()
            .findFirst()
            .map(otel -> otel.getPropagators().getTextMapPropagator())
            .orElseGet(W3CTraceContextPropagator::getInstance);
    return new PropagadorMensajeriaObservabilidad(
        catalogo, TextMapPropagator.composite(base, propagadorPlataforma));
  }
}
