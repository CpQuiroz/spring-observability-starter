package io.github.cpquiroz.observability.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.PropiedadesCabeceras;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

@DisplayName("ObservabilidadErrorAttributesCustomizer enriquece el JSON de error con cabeceras y traza desde el MDC")
class ObservabilidadErrorAttributesCustomizerTest {

  private final CatalogoCabeceras catalogo = new CatalogoCabeceras(new PropiedadesCabeceras());
  private final ObservabilidadErrorAttributesCustomizer customizer =
      new ObservabilidadErrorAttributesCustomizer(catalogo);

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Agrega las cabeceras propagables del catálogo desde el MDC al mapa de error attributes")
  void agregaCabecerasPropagablesDelMdcAlMapaDeErrorAttributes() {
    MDC.put(CampoObservabilidad.CORRELACION_ID, "CORR-abcd1234-5678-4abc-9def-abcdef012345");
    MDC.put(CampoObservabilidad.ID_EVENTO, "PROCESO_FALLIDO");
    WebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/procesos"));

    Map<String, Object> atributos = customizer.getErrorAttributes(request, ErrorAttributeOptions.defaults());

    assertThat(atributos)
        .containsEntry(CampoObservabilidad.CORRELACION_ID, "CORR-abcd1234-5678-4abc-9def-abcdef012345")
        .containsEntry(CampoObservabilidad.ID_EVENTO, "PROCESO_FALLIDO");
  }

  @Test
  @DisplayName("Copia traceId y spanId desde el MDC al mapa de error attributes cuando están presentes")
  void agregaTraceIdYSpanIdDelMdcCuandoEstanPresentes() {
    MDC.put("traceId", "0af7651916cd43dd8448eb211c80319c");
    MDC.put("spanId", "b7ad6b7169203331");
    WebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/procesos"));

    Map<String, Object> atributos = customizer.getErrorAttributes(request, ErrorAttributeOptions.defaults());

    assertThat(atributos)
        .containsEntry("traceId", "0af7651916cd43dd8448eb211c80319c")
        .containsEntry("spanId", "b7ad6b7169203331");
  }

  @Test
  @DisplayName("No agrega claves al mapa cuando el MDC no tiene valores para las cabeceras ni para la traza")
  void noAgregaClavesConValorNuloOEnBlanco() {
    WebRequest request = new ServletWebRequest(new MockHttpServletRequest("GET", "/procesos"));

    Map<String, Object> atributos = customizer.getErrorAttributes(request, ErrorAttributeOptions.defaults());

    assertThat(atributos).doesNotContainKey(CampoObservabilidad.CORRELACION_ID);
    assertThat(atributos).doesNotContainKey("traceId");
  }
}
