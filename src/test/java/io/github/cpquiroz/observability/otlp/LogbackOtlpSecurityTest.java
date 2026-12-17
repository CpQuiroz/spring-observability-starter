package io.github.cpquiroz.observability.otlp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Fija el contrato del fragmento OTLP: el MDC completo viaja al Collector (es el canal canonico
 * y los campos X-* del catalogo son el payload de negocio; el masking ocurre en origen al
 * escribir el MDC), y los atributos experimentales quedan apagados.
 */
@DisplayName("El fragmento Logback OTLP mantiene el contrato de captura hacia el Collector")
class LogbackOtlpSecurityTest {

  @Test
  @DisplayName("Captura el MDC completo y el key-value, con atributos experimentales apagados")
  void fragmentoOtlpCapturaMdcYApagaExperimentales() throws IOException {
    ClassPathResource resource = new ClassPathResource("logback-plataforma-otlp.xml");
    String xml = resource.getContentAsString(StandardCharsets.UTF_8);

    assertThat(xml)
        .contains("<captureMdcAttributes>*</captureMdcAttributes>")
        .contains("<captureKeyValuePairAttributes>true</captureKeyValuePairAttributes>")
        .contains("<captureExperimentalAttributes>false</captureExperimentalAttributes>");
  }
}
