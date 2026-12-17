package io.github.cpquiroz.observability.mascara;

import java.util.regex.Pattern;

/**
 * Bundles de patrones de PII con formato determinístico. El consumer los activa por property
 * boolean sin escribir regex — por autocompletado en IntelliJ.
 *
 * <p>Cada bundle es un regex compilado que matchea un formato conocido de valor sensible. El
 * {@link MotorMascara} reemplaza solo el tramo matcheado (enmascarado parcial).
 *
 * <p>Los patterns priorizan precision sobre cobertura: un falso positivo destruye informacion
 * operativa (folios, IDs, montos enmascarados por error), mientras que el falso negativo tiene
 * como respaldo la anotacion {@code @PII}, {@code mask=true} explicito y el redaction processor
 * del Collector. Los patterns se pueden ajustar en futuras versiones del starter sin que el
 * consumer cambie su configuración.
 */
public enum BundleMascara {

  /**
   * RUT chileno con o sin puntos, con dígito verificador. Matchea
   * {@code 12.345.678-9} y {@code 12345678-9} (incluye k/K como DV).
   */
  RUT_CHILENO(Pattern.compile("\\b\\d{1,2}\\.?\\d{3}\\.?\\d{3}-[0-9kK]\\b")),

  /**
   * Teléfono chileno. Matchea móviles con o sin prefijo ({@code +56 9 XXXX XXXX},
   * {@code 9XXXXXXXX}) y fijos <b>solo con prefijo +56/56</b> ({@code +56 2 2XXX XXXX}). Un
   * número fijo sin prefijo (8-9 dígitos pelados) NO matchea: colisiona con folios e IDs
   * internos — ese caso se cubre con {@code @PII} en el modelo.
   */
  TELEFONO_CHILENO(
      Pattern.compile(
          "(?<![\\d.-])(?:\\+?56[\\s-]?)?9[\\s-]?\\d{4}[\\s-]?\\d{4}(?![\\d-])"
              + "|(?<![\\d.-])\\+?56[\\s-]?[2-7][\\s-]?\\d{4}[\\s-]?\\d{4}(?![\\d-])")),

  /** Email genérico. */
  EMAIL(Pattern.compile("\\b[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}\\b")),

  /**
   * Tarjeta de crédito/débito con prefijo de emisor conocido (Visa, Mastercard, Amex,
   * Discover), 15-19 dígitos con o sin espacios/guiones. No valida Luhn — es detección por
   * formato. Una corrida arbitraria de dígitos sin prefijo de emisor NO matchea: colisiona con
   * timestamps epoch e IDs de mensajería.
   */
  TARJETA_CREDITO(
      Pattern.compile(
          "(?<!\\d)(?:4\\d{3}|5[1-5]\\d{2}|3[47]\\d{2}|6(?:011|5\\d{2}))(?:[\\s-]?\\d){11,15}(?!\\d)")),
  ;

  private final Pattern patron;

  BundleMascara(Pattern patron) {
    this.patron = patron;
  }

  public Pattern patron() {
    return patron;
  }
}
