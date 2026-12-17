package io.github.cpquiroz.observability.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.UrlPathHelper;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/** Evalua exclusiones comunes sin acoplar los filtros entre si. */
final class RutasExcluidas {

  private static final UrlPathHelper URL_HELPER = UrlPathHelper.defaultInstance;

  private final List<PathPattern> patrones;

  RutasExcluidas(List<String> patrones) {
    PathPatternParser parser = new PathPatternParser();
    this.patrones = patrones.stream().map(parser::parse).toList();
  }

  /**
   * Devuelve true cuando la ruta del request coincide con algun patron configurado. Uso previsto
   * dentro de {@code shouldNotFilter} en cada filtro concreto.
   */
  boolean excluye(HttpServletRequest request) {
    PathContainer path = PathContainer.parsePath(URL_HELPER.getPathWithinApplication(request));
    return patrones.stream().anyMatch(patron -> patron.matches(path));
  }
}
