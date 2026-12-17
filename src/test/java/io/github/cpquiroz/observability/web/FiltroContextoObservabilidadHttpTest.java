package io.github.cpquiroz.observability.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.PropiedadesCabeceras;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@DisplayName("FiltroContextoObservabilidadHttp poblá el MDC con cabeceras del catálogo y las refleja en el response")
class FiltroContextoObservabilidadHttpTest {

  private static final String CORRELACION = "CORR-98b431dc-fc99-4d01-a86f-b7aca4e755a7";
  private final FiltroContextoObservabilidadHttp filtro =
      new FiltroContextoObservabilidadHttp(
          new CatalogoCabeceras(new PropiedadesCabeceras()), List.of("/healthz"));

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Publica cabeceras del catálogo en el MDC durante la cadena, ignora Authorization y restaura al final")
  void exponeCabecerasConocidasDuranteLaCadenaYRestauraMdc() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/procesos");
    request.addHeader(CampoObservabilidad.CORRELACION_ID, CORRELACION);
    request.addHeader(CampoObservabilidad.ID_EVENTO, "PROCESO_CREADO");
    request.addHeader("Authorization", "Bearer secreto");
    MockHttpServletResponse response = new MockHttpServletResponse();
    String[] contextoDuranteCadena = new String[3];

    filtro.doFilter(
        request,
        response,
        (req, res) -> {
          contextoDuranteCadena[0] = MDC.get(CampoObservabilidad.CORRELACION_ID);
          contextoDuranteCadena[1] = MDC.get(CampoObservabilidad.ID_EVENTO);
          contextoDuranteCadena[2] = MDC.get("Authorization");
        });

    assertThat(contextoDuranteCadena).containsExactly(CORRELACION, "PROCESO_CREADO", null);
    assertThat(response.getHeader(CampoObservabilidad.CORRELACION_ID))
        .isEqualTo(CORRELACION);
    assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
  }

  @Test
  @DisplayName("Deja pasar los paths excluidos como /healthz sin poblar el MDC")
  void excluyeHealthSinExigirContexto() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/healthz");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filtro.doFilter(request, response, chain);

    assertThat(chain.getRequest()).isSameAs(request);
  }

  @Test
  @DisplayName("Genera correlación con prefijo CORR- y UUID v4 cuando el request no la incluye")
  void generaCorrelacionCuandoNoFueRecibida() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/procesos");
    request.addHeader(CampoObservabilidad.ID_EVENTO, "OBTENCION_CRP_IPS");
    MockHttpServletResponse response = new MockHttpServletResponse();
    String[] correlacionDuranteCadena = new String[1];

    filtro.doFilter(
        request,
        response,
        (req, res) ->
            correlacionDuranteCadena[0] = MDC.get(CampoObservabilidad.CORRELACION_ID));

    assertThat(correlacionDuranteCadena[0])
        .matches("CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    assertThat(response.getHeader(CampoObservabilidad.CORRELACION_ID))
        .isEqualTo(correlacionDuranteCadena[0]);
    assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
  }

  @Test
  @DisplayName("Descarta la correlación recibida cuando no cumple el patrón y genera una nueva")
  void generaCorrelacionInternaCuandoLaRecibidaEsInvalida() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/procesos");
    request.addHeader(CampoObservabilidad.CORRELACION_ID, "correlacion-invalida");
    request.addHeader(CampoObservabilidad.ID_EVENTO, "OBTENCION_CRP_IPS");
    MockHttpServletResponse response = new MockHttpServletResponse();
    String[] correlacionDuranteCadena = new String[1];

    filtro.doFilter(
        request,
        response,
        (req, res) ->
            correlacionDuranteCadena[0] = MDC.get(CampoObservabilidad.CORRELACION_ID));

    assertThat(correlacionDuranteCadena[0])
        .matches("CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    assertThat(response.getHeader(CampoObservabilidad.CORRELACION_ID))
        .isEqualTo(correlacionDuranteCadena[0]);
  }
}
