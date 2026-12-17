package io.github.cpquiroz.observability.cabeceras;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Catalogo compilado y consultable de cabeceras observables. Es la fuente unica de verdad para el
 * filtro HTTP, los propagadores, el interceptor Feign y las utilidades de mensajeria.
 *
 * <p>Se construye a partir de {@link PropiedadesCabeceras} y expone vistas indexadas por rol
 * (propagables, con autogeneracion) para evitar filtros repetidos en cada llamada.
 *
 * <p>Invariantes validadas al construir (fail-fast en el arranque):
 *
 * <ul>
 *   <li>No hay nombres duplicados, comparados case-insensitive (RFC 9110): una cabecera
 *       adicional no puede pisar una core ni a otra adicional.
 *   <li>Una cabecera con mascara activa no puede ser propagable: el valor enmascarado existe
 *       solo en el MDC local, jamas viaja.
 *   <li>Los regex de patron y de mascara compilan, y el reemplazo de la mascara es aplicable
 *       (backreferences validas).
 * </ul>
 */
public final class CatalogoCabeceras {

  private final Map<String, DefinicionCabecera> porNombre;
  private final List<DefinicionCabecera> todas;
  private final List<DefinicionCabecera> propagables;
  private final List<DefinicionCabecera> conAutogeneracion;
  private final DefinicionCabecera correlacion;
  private final DefinicionCabecera evento;

  public CatalogoCabeceras(PropiedadesCabeceras propiedades) {
    Map<String, DefinicionCabecera> indice = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    Map<String, DefinicionCabecera> enOrden = new LinkedHashMap<>();
    DefinicionCabecera correlacionCompilada = null;
    DefinicionCabecera eventoCompilado = null;
    if (propiedades.getCorrelacion().isHabilitada()) {
      correlacionCompilada = compilar(propiedades.getCorrelacion());
      agregar(indice, enOrden, correlacionCompilada);
    }
    if (propiedades.getEvento().isHabilitada()) {
      eventoCompilado = compilar(propiedades.getEvento());
      agregar(indice, enOrden, eventoCompilado);
    }
    for (PropiedadesCabeceras.CabeceraAdicional adicional : propiedades.getAdicionales()) {
      agregar(indice, enOrden, compilar(adicional));
    }
    this.porNombre = Collections.unmodifiableMap(indice);
    this.correlacion = correlacionCompilada;
    this.evento = eventoCompilado;
    this.todas = List.copyOf(enOrden.values());
    this.propagables = filtrar(todas, DefinicionCabecera::propagar);
    this.conAutogeneracion = filtrar(todas, DefinicionCabecera::tieneAutogeneracion);
  }

  /** Todas las cabeceras del catalogo, en el orden en que fueron declaradas. */
  public List<DefinicionCabecera> todas() {
    return todas;
  }

  /** Cabeceras que el interceptor Feign y el propagador de salida deben incluir. */
  public List<DefinicionCabecera> propagables() {
    return propagables;
  }

  /** Cabeceras que los puntos de entrada deben generar cuando el request o mensaje no las trae. */
  public List<DefinicionCabecera> conAutogeneracion() {
    return conAutogeneracion;
  }

  public Optional<DefinicionCabecera> definicion(String nombre) {
    return Optional.ofNullable(porNombre.get(nombre));
  }

  /**
   * Devuelve la cabecera core de correlacion, o {@link Optional#empty()} si fue desactivada con
   * {@code plataforma.observabilidad.cabeceras.correlacion.habilitada=false}.
   */
  public Optional<DefinicionCabecera> correlacion() {
    return Optional.ofNullable(correlacion);
  }

  /**
   * Devuelve la cabecera core de evento, o {@link Optional#empty()} si fue desactivada con
   * {@code plataforma.observabilidad.cabeceras.evento.habilitada=false}.
   */
  public Optional<DefinicionCabecera> evento() {
    return Optional.ofNullable(evento);
  }

  /**
   * Devuelve true cuando la cabecera existe en el catalogo. La comparacion es case-insensitive,
   * como los nombres de header HTTP (RFC 9110).
   */
  public boolean contiene(String nombre) {
    return nombre != null && porNombre.containsKey(nombre);
  }

  /**
   * Genera un valor para la cabecera indicada segun su prefijo configurado. Devuelve null cuando
   * la cabecera no existe o no tiene autogeneracion.
   */
  public String autogenerar(String nombre) {
    DefinicionCabecera definicion = nombre == null ? null : porNombre.get(nombre);
    if (definicion == null || !definicion.tieneAutogeneracion()) {
      return null;
    }
    return definicion.autogenerarPrefijo() + UUID.randomUUID();
  }

  private static DefinicionCabecera compilar(PropiedadesCabeceras.Correlacion core) {
    return new DefinicionCabecera(
        core.getNombre(),
        core.isPropagar(),
        compilarPatron(core.getPatron(), core.getNombre()),
        core.isAutogenerar() ? core.getAutogenerarPrefijo() : null,
        compilarMascara(core.getMascara(), core.getNombre()));
  }

  private static DefinicionCabecera compilar(PropiedadesCabeceras.Evento core) {
    return new DefinicionCabecera(
        core.getNombre(),
        core.isPropagar(),
        compilarPatron(core.getPatron(), core.getNombre()),
        null,
        compilarMascara(core.getMascara(), core.getNombre()));
  }

  private static DefinicionCabecera compilar(PropiedadesCabeceras.CabeceraAdicional adicional) {
    if (adicional.getNombre() == null || adicional.getNombre().isBlank()) {
      throw new IllegalArgumentException(
          "Cabecera adicional sin nombre en plataforma.observabilidad.cabeceras.adicionales");
    }
    return new DefinicionCabecera(
        adicional.getNombre(),
        adicional.isPropagar(),
        compilarPatron(adicional.getPatron(), adicional.getNombre()),
        adicional.getAutogenerarPrefijo(),
        compilarMascara(adicional.getMascara(), adicional.getNombre()));
  }

  private static MascaraCabecera compilarMascara(
      PropiedadesCabeceras.Mascara config, String nombreCabecera) {
    if (config == null || !config.isActiva()) {
      return MascaraCabecera.sinMascara();
    }
    Pattern patron = compilarPatron(config.getPatron(), nombreCabecera + " (mascara.patron)");
    validarReemplazo(patron, config.getReemplazo(), nombreCabecera);
    return new MascaraCabecera(true, patron, config.getReemplazo());
  }

  /**
   * Valida en el arranque que el reemplazo de la mascara sea aplicable como replacement de
   * regex: backreferences {@code $n} dentro del rango de grupos del patron, {@code ${nombre}}
   * existente, sin {@code $} ni {@code \} colgantes. Sin esta validacion el error explotaria
   * por primera vez dentro del filtro HTTP, en caliente y por request.
   */
  private static void validarReemplazo(Pattern patron, String reemplazo, String nombreCabecera) {
    if (patron == null || reemplazo == null) {
      return;
    }
    int grupos = patron.matcher("").groupCount();
    for (int i = 0; i < reemplazo.length(); i++) {
      char c = reemplazo.charAt(i);
      if (c == '\\') {
        i++;
        if (i >= reemplazo.length()) {
          throw reemplazoInvalido(nombreCabecera, "backslash colgante al final del reemplazo");
        }
      } else if (c == '$') {
        int j = i + 1;
        if (j >= reemplazo.length()) {
          throw reemplazoInvalido(nombreCabecera, "'$' colgante al final del reemplazo");
        }
        char siguiente = reemplazo.charAt(j);
        if (siguiente == '{') {
          int cierre = reemplazo.indexOf('}', j);
          if (cierre < 0) {
            throw reemplazoInvalido(nombreCabecera, "'${' sin '}' de cierre");
          }
          String nombreGrupo = reemplazo.substring(j + 1, cierre);
          if (!patron.namedGroups().containsKey(nombreGrupo)) {
            throw reemplazoInvalido(
                nombreCabecera, "el patron no define el grupo ${" + nombreGrupo + "}");
          }
          i = cierre;
        } else if (Character.isDigit(siguiente)) {
          int primerGrupo = siguiente - '0';
          if (primerGrupo > grupos) {
            throw reemplazoInvalido(
                nombreCabecera,
                "el patron define " + grupos + " grupo(s) y el reemplazo usa $" + primerGrupo);
          }
          i = j;
        } else {
          throw reemplazoInvalido(
              nombreCabecera, "'$' debe ir seguido de un digito o de ${nombre}");
        }
      }
    }
  }

  private static IllegalArgumentException reemplazoInvalido(String nombreCabecera, String causa) {
    return new IllegalArgumentException(
        "Reemplazo de mascara invalido para cabecera " + nombreCabecera + ": " + causa);
  }

  private static Pattern compilarPatron(String patron, String nombreCabecera) {
    if (patron == null || patron.isBlank()) {
      return null;
    }
    try {
      return Pattern.compile(patron);
    } catch (PatternSyntaxException error) {
      throw new IllegalArgumentException(
          "Patron regex invalido para cabecera " + nombreCabecera + ": " + error.getMessage(),
          error);
    }
  }

  private static void agregar(
      Map<String, DefinicionCabecera> indice,
      Map<String, DefinicionCabecera> enOrden,
      DefinicionCabecera definicion) {
    if (definicion.mascara().activa() && definicion.propagar()) {
      throw new IllegalArgumentException(
          "Cabecera "
              + definicion.nombre()
              + ": mascara.activa=true es incompatible con propagar=true. Una cabecera"
              + " enmascarada no debe viajar a otros servicios; configura propagar=false o"
              + " desactiva la mascara.");
    }
    if (indice.putIfAbsent(definicion.nombre(), definicion) != null) {
      throw new IllegalArgumentException(
          "Cabecera duplicada en el catalogo (comparacion case-insensitive): "
              + definicion.nombre());
    }
    enOrden.put(definicion.nombre(), definicion);
  }

  private static List<DefinicionCabecera> filtrar(
      List<DefinicionCabecera> fuente, java.util.function.Predicate<DefinicionCabecera> criterio) {
    List<DefinicionCabecera> resultado = new ArrayList<>();
    for (DefinicionCabecera definicion : fuente) {
      if (criterio.test(definicion)) {
        resultado.add(definicion);
      }
    }
    return List.copyOf(resultado);
  }
}
