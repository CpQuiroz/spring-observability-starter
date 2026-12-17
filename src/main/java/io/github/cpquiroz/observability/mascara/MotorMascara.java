package io.github.cpquiroz.observability.mascara;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Motor de masking en origen. Aplica los bundles activados por configuracion y los patrones
 * custom del consumer sobre los valores resueltos por {@code @ObservedField}.
 *
 * <p>Regla: cada pattern activo que matchea reemplaza <b>solo el tramo matcheado</b> del valor
 * (enmascarado parcial). Un mensaje {@code "Proceso 12.345.678-9 finalizado"} queda
 * {@code "Proceso ***** finalizado"} — el resto del contenido se conserva. Todos los patterns se
 * aplican en secuencia: un valor puede contener mas de un tipo de dato sensible.
 *
 * <p>Uso: {@code motorMascara.enmascarar(valor)} devuelve el valor con los tramos sensibles
 * reemplazados, o el valor original si nada matchea. Patron heredado de la capa de masking
 * global de {@code io.github.darkona:logged}.
 */
public final class MotorMascara {

  private final List<Pattern> patterns;
  private final String reemplazo;
  private final boolean vacio;

  public MotorMascara(List<Pattern> patterns, String reemplazo) {
    this.patterns = List.copyOf(patterns);
    this.reemplazo = reemplazo;
    this.vacio = this.patterns.isEmpty();
  }

  /**
   * @return true cuando no hay patterns activos. Útil para chequeos de "hay masking configurado".
   */
  public boolean vacio() {
    return vacio;
  }

  /** String de reemplazo configurado. Sirve para masking explícito por marca del consumer. */
  public String reemplazo() {
    return reemplazo;
  }

  /**
   * Aplica masking al valor: cada tramo que matchea un pattern activo se reemplaza por el
   * string de reemplazo. Devuelve el valor original si ninguno matchea o el motor esta vacio.
   */
  public String enmascarar(String valor) {
    if (valor == null || vacio) {
      return valor;
    }
    String resultado = valor;
    String reemplazoLiteral = Matcher.quoteReplacement(reemplazo);
    for (Pattern p : patterns) {
      Matcher matcher = p.matcher(resultado);
      if (matcher.find()) {
        resultado = matcher.replaceAll(reemplazoLiteral);
      }
    }
    return resultado;
  }

  /**
   * Compila un pattern y lo agrega a una lista mutable. Lanza {@link IllegalArgumentException}
   * con contexto claro si el regex no es válido — un typo en la config no debe fallar en runtime
   * sin explicación.
   */
  public static void compilarYAgregar(List<Pattern> destino, String regex, String contexto) {
    if (regex == null || regex.isBlank()) {
      return;
    }
    try {
      destino.add(Pattern.compile(regex));
    } catch (PatternSyntaxException error) {
      throw new IllegalArgumentException(
          "Regex inválido en " + contexto + ": " + error.getMessage(), error);
    }
  }

  /** Fábrica para el caso trivial de motor vacío. */
  public static MotorMascara vacio(String reemplazo) {
    return new MotorMascara(new ArrayList<>(), reemplazo);
  }
}
