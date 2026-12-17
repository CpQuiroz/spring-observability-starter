package io.github.cpquiroz.observability.propagacion;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.context.propagation.TextMapSetter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.MDC;

/**
 * {@link TextMapPropagator} que inyecta y extrae las cabeceras del catalogo marcadas como
 * {@code propagar=true}. Se compone con W3C o Baggage via
 * {@link TextMapPropagator#composite(TextMapPropagator...)}.
 *
 * <p>La inyeccion lee del {@link Context} recibido si el consumer guardo el valor alli. Cae al MDC
 * cuando el context no contiene el valor.
 *
 * <p>La extraccion no muta el MDC. Guarda cada valor en el {@link Context} bajo una
 * {@link ContextKey} indexada por nombre de cabecera. El caller decide si trasladar al MDC.
 */
public final class PropagadorPlataformaTextMap implements TextMapPropagator {

  private final CatalogoCabeceras catalogo;
  private final List<String> nombresPropagables;
  private final Map<String, ContextKey<String>> claves = new ConcurrentHashMap<>();

  /**
   * @param catalogo fuente de las cabeceras a propagar. El propagador solo procesa las cabeceras
   *     con {@code propagar=true}.
   */
  public PropagadorPlataformaTextMap(CatalogoCabeceras catalogo) {
    this.catalogo = catalogo;
    // fields() se invoca por cada inyeccion en algunos SDK: precomputado, el catalogo es
    // inmutable.
    this.nombresPropagables =
        catalogo.propagables().stream().map(DefinicionCabecera::nombre).toList();
  }

  @Override
  public List<String> fields() {
    return nombresPropagables;
  }

  @Override
  public <C> void inject(Context context, C carrier, TextMapSetter<C> setter) {
    if (carrier == null) {
      return;
    }
    for (DefinicionCabecera definicion : catalogo.propagables()) {
      String valor = leer(context, definicion.nombre());
      // Misma politica de sanitizacion que PropagadorCabecerasObservabilidad: un valor que no
      // cumple el patron del catalogo no viaja.
      if (definicion.esValido(valor)) {
        setter.set(carrier, definicion.nombre(), valor.trim());
      }
    }
  }

  @Override
  public <C> Context extract(Context context, C carrier, TextMapGetter<C> getter) {
    if (carrier == null) {
      return context;
    }
    Context resultado = context;
    for (DefinicionCabecera definicion : catalogo.propagables()) {
      String valor = getter.get(carrier, definicion.nombre());
      if (valor != null && !valor.isBlank()) {
        resultado = resultado.with(claveFor(definicion.nombre()), valor.trim());
      }
    }
    return resultado;
  }

  /**
   * Vuelca los valores extraidos del {@link Context} a un mapa {@code nombre -> valor}. Util para
   * pasar al {@link io.github.cpquiroz.observability.contexto.ContextoObservabilidad#abrir(Map)} al recibir un
   * mensaje.
   */
  public Map<String, String> extraidasDe(Context context) {
    Map<String, String> resultado = new LinkedHashMap<>();
    for (DefinicionCabecera definicion : catalogo.propagables()) {
      String valor = context.get(claveFor(definicion.nombre()));
      if (valor != null && !valor.isBlank()) {
        resultado.put(definicion.nombre(), valor);
      }
    }
    return Map.copyOf(resultado);
  }

  private String leer(Context context, String nombre) {
    String desdeContexto = context.get(claveFor(nombre));
    if (desdeContexto != null && !desdeContexto.isBlank()) {
      return desdeContexto;
    }
    return MDC.get(nombre);
  }

  private ContextKey<String> claveFor(String nombre) {
    return claves.computeIfAbsent(nombre, ContextKey::named);
  }
}
