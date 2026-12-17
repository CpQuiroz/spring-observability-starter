package io.github.cpquiroz.observability.cabeceras;

import java.util.regex.Pattern;

/**
 * Definicion inmutable y ya compilada de una cabecera observable. La construye
 * {@link CatalogoCabeceras} a partir de {@link PropiedadesCabeceras}, tanto para las cabeceras
 * core (correlacion, evento) como para las cabeceras adicionales del consumer.
 *
 * <p>El catalogo no valida contratos ni rechaza requests: una cabecera con formato invalido
 * simplemente se descarta (sanitizacion). La validacion de contrato pertenece al gateway o a la
 * aplicacion, no a la capa de observabilidad.
 *
 * @param nombre nombre del header HTTP y clave del MDC. La busqueda en el catalogo es
 *     case-insensitive (RFC 9110), pero la propagacion usa este nombre canonico.
 * @param propagar indica si el interceptor Feign y el propagador de salida deben incluir esta
 *     cabecera en las llamadas y mensajes salientes. Incompatible con una mascara activa: una
 *     cabecera enmascarada no viaja.
 * @param patron regex opcional que sanitiza el valor recibido: un valor que no cumple se
 *     descarta. Puede ser null.
 * @param autogenerarPrefijo prefijo del valor autogenerado cuando la cabecera no viene. Si es
 *     null o vacio, no se autogenera. El valor resultante es {@code prefijo + UUID}. La
 *     autogeneracion ocurre solo en los puntos de entrada (filtro HTTP, propagador de
 *     mensajeria), nunca en el aspecto.
 * @param mascara politica de enmascaramiento aplicada al valor antes de escribirlo al MDC. Ver
 *     {@link MascaraCabecera}.
 */
public record DefinicionCabecera(
    String nombre,
    boolean propagar,
    Pattern patron,
    String autogenerarPrefijo,
    MascaraCabecera mascara) {

  public boolean tieneAutogeneracion() {
    return autogenerarPrefijo != null && !autogenerarPrefijo.isBlank();
  }

  /**
   * Valida el valor recibido. Un valor es valido cuando no esta en blanco, no supera 256
   * caracteres, no contiene CR ni LF, y cumple el patron si esta definido.
   */
  public boolean esValido(String valor) {
    if (valor == null) {
      return false;
    }
    String trimmed = valor.trim();
    if (trimmed.isBlank() || trimmed.length() > 256) {
      return false;
    }
    if (trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0) {
      return false;
    }
    if (patron != null && !patron.matcher(trimmed).matches()) {
      return false;
    }
    return true;
  }

  /**
   * Aplica la politica de masking al valor antes de escribirlo al MDC (y por lo tanto a los
   * logs). Si {@link MascaraCabecera#activa()} es false, devuelve el valor original.
   *
   * <p>La propagacion de salida no enmascara: el catalogo garantiza en su construccion que una
   * cabecera con mascara activa no es propagable.
   */
  public String enmascararParaMdc(String valor) {
    return mascara.aplicar(valor);
  }
}
