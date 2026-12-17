package io.github.cpquiroz.observability.cabeceras;

import java.util.regex.Pattern;

/**
 * Politica de enmascaramiento aplicada al valor de una cabecera del catalogo al escribirlo al
 * MDC.
 *
 * <p>Tres modos:
 *
 * <ul>
 *   <li><b>Reemplazo completo</b> — {@code activa=true} y {@code patron=null}. El valor se
 *       reemplaza por {@link #reemplazo()} completo.
 *   <li><b>Reemplazo por regex</b> — {@code activa=true} y {@code patron!=null}. El regex se
 *       aplica al valor y los grupos capturados se sustituyen segun {@link #reemplazo()}
 *       (soporta backreferences {@code $1}, {@code $2}). Util para dejar visibles algunos
 *       digitos, por ejemplo tarjeta {@code 1234********5678}.
 *   <li><b>Sin masking</b> — {@code activa=false}. Devuelve el valor original.
 * </ul>
 *
 * <p>Una cabecera con mascara activa no puede ser propagable: el catalogo lo valida al
 * construirse. El valor enmascarado existe solo en el MDC y los logs locales.
 */
public record MascaraCabecera(boolean activa, Pattern patron, String reemplazo) {

  public static MascaraCabecera sinMascara() {
    return new MascaraCabecera(false, null, null);
  }

  /** Aplica la mascara al valor. Devuelve el valor original si {@link #activa()} es false. */
  public String aplicar(String valor) {
    if (!activa || valor == null || valor.isEmpty()) {
      return valor;
    }
    String reemplazoEfectivo = reemplazo == null ? "*****" : reemplazo;
    if (patron == null) {
      return reemplazoEfectivo;
    }
    return patron.matcher(valor).replaceAll(reemplazoEfectivo);
  }
}
