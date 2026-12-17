package io.github.cpquiroz.observability.web;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import io.github.cpquiroz.observability.contexto.ContextoObservabilidad;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Traslada al MDC las cabeceras del catalogo presentes en el request. Autogenera las que tienen
 * prefijo configurado y no llegaron — este filtro es el punto de entrada HTTP y el unico lugar
 * (junto con el propagador de mensajeria) donde se autogeneran valores; el aspecto solo lee.
 * Restaura el MDC al terminar la cadena.
 *
 * <p>Las cabeceras propagables se devuelven ademas como headers del response, para que el
 * cliente pueda correlacionar su llamada con los logs del servidor. Las cabeceras con mascara
 * activa nunca se devuelven ni viajan: existen solo en el MDC (el catalogo garantiza que una
 * cabecera enmascarada no es propagable).
 */
public final class FiltroContextoObservabilidadHttp extends OncePerRequestFilter {

  private final CatalogoCabeceras catalogo;
  private final RutasExcluidas rutasExcluidas;

  public FiltroContextoObservabilidadHttp(CatalogoCabeceras catalogo, List<String> rutasExcluidas) {
    this.catalogo = catalogo;
    this.rutasExcluidas = new RutasExcluidas(rutasExcluidas);
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return rutasExcluidas.excluye(request);
  }

  /**
   * El filtro se re-aplica en el dispatch ASYNC ({@code DeferredResult}, {@code Callable},
   * SSE): el hilo del dispatch es distinto al del request original y su MDC arranca vacio. Sin
   * esto, los logs del procesamiento asincrono saldrian sin correlacion. El re-dispatch reusa
   * los atributos resueltos en el primer paso (via {@link #ATRIBUTO_REQUEST_CABECERAS}), asi
   * que no se autogeneran valores nuevos.
   */
  @Override
  protected boolean shouldNotFilterAsyncDispatch() {
    return false;
  }

  /**
   * Nombre del request attribute donde se copian las cabeceras del catalogo. El
   * {@link ObservabilidadErrorAttributesCustomizer} lo lee para enriquecer respuestas de error
   * que se construyen despues del cierre del MDC.
   */
  public static final String ATRIBUTO_REQUEST_CABECERAS =
      "io.github.cpquiroz.observability.web.cabecerasObservabilidad";

  @Override
  @SuppressWarnings({"try", "PMD.UnusedLocalVariable"})
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    Map<String, String> atributos = atributosPrevios(request);
    if (atributos == null) {
      atributos = resolverAtributos(request);
      for (DefinicionCabecera definicion : catalogo.propagables()) {
        String valor = atributos.get(definicion.nombre());
        if (valor != null) {
          response.setHeader(definicion.nombre(), valor);
        }
      }
      request.setAttribute(ATRIBUTO_REQUEST_CABECERAS, Map.copyOf(atributos));
    }
    try (var alcance = ContextoObservabilidad.abrir(atributos)) {
      filterChain.doFilter(request, response);
    }
  }

  /**
   * En un dispatch ASYNC los atributos ya fueron resueltos en el primer paso del filtro; se
   * reusan para que la correlacion no cambie entre el request original y el dispatch.
   */
  @SuppressWarnings("unchecked")
  private static Map<String, String> atributosPrevios(HttpServletRequest request) {
    Object previo = request.getAttribute(ATRIBUTO_REQUEST_CABECERAS);
    return previo instanceof Map<?, ?> mapa ? (Map<String, String>) mapa : null;
  }

  private Map<String, String> resolverAtributos(HttpServletRequest request) {
    Map<String, String> atributos = new LinkedHashMap<>();
    for (DefinicionCabecera definicion : catalogo.todas()) {
      String recibido = request.getHeader(definicion.nombre());
      if (definicion.esValido(recibido)) {
        atributos.put(definicion.nombre(), definicion.enmascararParaMdc(recibido.trim()));
      } else if (definicion.tieneAutogeneracion()) {
        atributos.put(
            definicion.nombre(),
            definicion.enmascararParaMdc(catalogo.autogenerar(definicion.nombre())));
      }
    }
    return atributos;
  }
}
