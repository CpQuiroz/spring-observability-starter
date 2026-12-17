package io.github.cpquiroz.observability.mascara;

import java.util.Objects;

/**
 * Wrapper explicito para valores de informacion personal en logs custom del consumer. El
 * {@code toString()} devuelve el string de reemplazo, de modo que un
 * {@code log.info("rut={}", ValorSensible.of(rut))} sale enmascarado sin configurar nada.
 *
 * <p>Uso tipico:
 *
 * <pre>{@code
 * log.info("procesando rut={} tarjeta={}", ValorSensible.of(rut), ValorSensible.of(tarjeta));
 * }</pre>
 *
 * <p>El wrapper es opt-in por sitio: cada log donde el consumer sabe que hay PII lo usa
 * explicitamente. Sirve para casos donde la PII no tiene un formato reconocible por los bundles
 * (nombres, direcciones libres, IDs internos con formato ambiguo).
 *
 * <p>Comparado con las otras capas de masking:
 *
 * <ul>
 *   <li>Bundle de valor: el {@link MotorMascara} lo detecta por regex sobre el string resuelto
 *       por {@code @ObservedField}. No requiere ayuda del consumer.
 *   <li>{@link PII} en el DTO o parametro: opt-in en el modelo, el aspecto lo detecta.
 *   <li>{@code ValorSensible.of(...)}: opt-in en cada log, el consumer lo escribe.
 *   <li>Redaction processor del OpenTelemetry Collector: red de seguridad global fuera del
 *       proceso (responsabilidad de infraestructura).
 * </ul>
 *
 * <p>El reemplazo es la constante {@code *****}, deliberadamente no configurable: un estado
 * global mutable configurado por bean sorprende en tests y en JVMs con varios contextos. La
 * property {@code plataforma.observabilidad.aspecto.mascara.reemplazo} aplica al motor y al catalogo
 * de cabeceras, no a este wrapper.
 */
public final class ValorSensible {

  /** Reemplazo fijo que devuelve {@link #toString()}. */
  public static final String REEMPLAZO = "*****";

  private final Object valorOculto;

  private ValorSensible(Object valorOculto) {
    this.valorOculto = valorOculto;
  }

  /** Envuelve un valor para que su {@code toString()} devuelva {@link #REEMPLAZO}. */
  public static ValorSensible of(Object valor) {
    return new ValorSensible(valor);
  }

  /**
   * Devuelve el valor original envuelto. Uso restringido a codigo de instrumentacion que
   * necesita el valor crudo — por ejemplo, un test que verifica la logica antes del
   * enmascaramiento.
   */
  public Object valorOriginal() {
    return valorOculto;
  }

  @Override
  public String toString() {
    return REEMPLAZO;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) return true;
    if (!(other instanceof ValorSensible otro)) return false;
    return Objects.equals(this.valorOculto, otro.valorOculto);
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(valorOculto);
  }
}
