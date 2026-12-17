package io.github.cpquiroz.ejemplo.visor.modelo;

import java.util.Map;

/**
 * Una serie de métrica tal como llegó por OTLP.
 *
 * <p>Cada combinación distinta de {@code tags} es una serie temporal independiente — que es
 * exactamente la razón por la que un identificador no puede ser tag.
 */
public record MetricaRecibida(
    String nombre, String tipo, String servicio, double valor, Map<String, String> tags) {

  /** Clave de identidad de la serie: nombre + tags. Dos series distintas si difieren. */
  public String clave() {
    return nombre + tags;
  }
}
