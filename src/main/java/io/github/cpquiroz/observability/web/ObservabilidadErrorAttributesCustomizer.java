package io.github.cpquiroz.observability.web;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.WebRequest;

/**
 * Enriquece el mapa de {@code ErrorAttributes} que Spring Boot construye para las respuestas de
 * error con las cabeceras propagables del catalogo y con {@code traceId}, {@code spanId} si
 * estan en el MDC.
 *
 * <p>Un cliente que recibe un error puede pegarle a Grafana o similar con esas claves y encontrar
 * los logs del server. Sin este customizer, un 500 sale sin correlacion y el cliente queda a
 * ciegas.
 *
 * <p>Este bean no loguea ni decide el shape de la respuesta ni mapea excepciones a status codes.
 * Solo agrega metadata de observabilidad. El shape del error, el mapeo de excepciones y la
 * politica de exposicion son responsabilidad del consumer o de un starter de error handling
 * separado.
 *
 * <p><b>Origen de las cabeceras.</b> El customizer prefiere el request attribute que deposita
 * {@link FiltroContextoObservabilidadHttp#ATRIBUTO_REQUEST_CABECERAS} durante el pipeline del
 * filter, porque el MDC ya se cerro para cuando Spring Boot construye la respuesta de error.
 * Como fallback, lee del MDC (util para errores emitidos antes o fuera del filter chain).
 */
public final class ObservabilidadErrorAttributesCustomizer extends DefaultErrorAttributes {

  private final CatalogoCabeceras catalogo;

  public ObservabilidadErrorAttributesCustomizer(CatalogoCabeceras catalogo) {
    this.catalogo = catalogo;
  }

  @Override
  public Map<String, Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
    Map<String, Object> atributos = super.getErrorAttributes(request, options);
    Map<String, String> desdeRequest = leerRequestAttribute(request);
    for (DefinicionCabecera definicion : catalogo.propagables()) {
      String nombre = definicion.nombre();
      String valor = desdeRequest.getOrDefault(nombre, MDC.get(nombre));
      agregarSiPresente(atributos, nombre, valor);
    }
    agregarSiPresente(atributos, "traceId", MDC.get("traceId"));
    agregarSiPresente(atributos, "spanId", MDC.get("spanId"));
    return atributos;
  }

  @SuppressWarnings("unchecked")
  private Map<String, String> leerRequestAttribute(WebRequest request) {
    if (!(request instanceof NativeWebRequest nativo)) {
      return Map.of();
    }
    HttpServletRequest http = nativo.getNativeRequest(HttpServletRequest.class);
    if (http == null) return Map.of();
    Object obj = http.getAttribute(FiltroContextoObservabilidadHttp.ATRIBUTO_REQUEST_CABECERAS);
    return obj instanceof Map map ? (Map<String, String>) map : Map.of();
  }

  private void agregarSiPresente(Map<String, Object> atributos, String clave, String valor) {
    if (valor != null && !valor.isBlank() && !atributos.containsKey(clave)) {
      atributos.put(clave, valor);
    }
  }
}
