package io.github.cpquiroz.observability.autoconfigure;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;

/**
 * Conecta el {@code OpenTelemetryAppender} de Logback (registrado por
 * {@code logback-plataforma-otlp.xml}) con el {@link OpenTelemetry} que autoconfigura Spring Boot.
 *
 * <p>El appender de Logback arranca "dormido": serializa eventos pero no tiene a donde
 * mandarlos hasta que alguien invoca {@code OpenTelemetryAppender.install(openTelemetry)}.
 * Spring Boot autoconfigura el {@code SdkLoggerProvider} y los exporters OTLP, pero <b>no
 * instala el appender</b> — sin este autoconfig, los logs jamas salen por OTLP aunque toda la
 * configuracion parezca correcta (verificado contra un Collector real: llegaban metricas y
 * trazas pero ningun log).
 */
@AutoConfiguration(
    afterName =
        "org.springframework.boot.actuate.autoconfigure.opentelemetry.OpenTelemetryAutoConfiguration")
@ConditionalOnClass({OpenTelemetry.class, OpenTelemetryAppender.class})
public class OtlpLogbackAppenderAutoConfiguration {

  @Bean
  @ConditionalOnBean(OpenTelemetry.class)
  InitializingBean instaladorOpenTelemetryAppender(OpenTelemetry openTelemetry) {
    return () -> OpenTelemetryAppender.install(openTelemetry);
  }
}
