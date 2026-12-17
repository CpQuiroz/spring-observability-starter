package io.github.cpquiroz.observability.propagacion;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import io.github.cpquiroz.observability.contexto.ContextoObservabilidad;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Helper que expone las cabeceras propagables del catalogo con los valores actuales del MDC. Uso
 * tipico: un {@link BiConsumer} que agrega cada cabecera al RequestTemplate de un cliente HTTP
 * saliente (por ejemplo el interceptor Feign del starter).
 *
 * <p>Solo devuelve cabeceras marcadas como {@code propagar=true} en el catalogo, con valor no
 * blanco y que cumple el patron declarado en la {@link DefinicionCabecera}. Un valor invalido en
 * el MDC no viaja.
 *
 * <p>Para propagacion via {@code io.opentelemetry.context.propagation.TextMapPropagator}, ver
 * {@link PropagadorPlataformaTextMap}.
 */
public final class PropagadorCabecerasObservabilidad {

  private final CatalogoCabeceras catalogo;

  public PropagadorCabecerasObservabilidad(CatalogoCabeceras catalogo) {
    this.catalogo = catalogo;
  }

  /**
   * Devuelve una copia inmutable de las cabeceras propagables validas presentes en el MDC. Las
   * cabeceras con {@code propagar=false} o valor invalido se omiten.
   *
   * <p>El valor viaja siempre crudo: el catalogo garantiza que una cabecera con mascara activa
   * no es propagable, asi que el MDC de una propagable nunca contiene un valor enmascarado.
   */
  public Map<String, String> cabecerasActuales() {
    Map<String, String> cabeceras = new LinkedHashMap<>();
    Map<String, String> mdc = ContextoObservabilidad.actual();
    for (DefinicionCabecera definicion : catalogo.propagables()) {
      String valor = mdc.get(definicion.nombre());
      if (definicion.esValido(valor)) {
        cabeceras.put(definicion.nombre(), valor.trim());
      }
    }
    return Map.copyOf(cabeceras);
  }

  /**
   * Entrega cada cabecera propagable al {@link BiConsumer} destino. Uso: adaptar al setter de un
   * cliente HTTP o de un mensaje saliente.
   *
   * <pre>{@code
   * propagador.propagar((nombre, valor) -> requestTemplate.header(nombre, valor));
   * }</pre>
   */
  public void propagar(BiConsumer<String, String> destino) {
    cabecerasActuales().forEach(destino);
  }
}
