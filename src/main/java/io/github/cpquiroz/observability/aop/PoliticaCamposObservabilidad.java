package io.github.cpquiroz.observability.aop;

/**
 * Politica aplicada por el aspecto sobre los {@link ObservedField} declarados en un
 * {@link ObservedProcess}. Valida el nombre de cada campo antes de resolverlo y normaliza el
 * valor antes de escribirlo al MDC o al log.
 *
 * <p>El starter provee {@link PoliticaCamposObservabilidadPredeterminada} como default, que
 * rechaza nombres tipicos de credenciales o payloads completos. Un consumer que necesita una
 * politica distinta expone un bean propio del tipo {@link PoliticaCamposObservabilidad} y el
 * autoconfig lo respeta.
 */
public interface PoliticaCamposObservabilidad {

  /**
   * Valida el nombre del campo. Lanza {@link IllegalStateException} si el nombre no cumple la
   * politica. Se llama antes de resolver el valor.
   */
  void validarNombre(String nombre);

  /**
   * Normaliza el valor resuelto antes de escribirlo al MDC o al log. El default suele hacer
   * {@code trim()}. Puede devolver null para descartar el campo.
   */
  String normalizarValor(String nombre, String valor);
}
