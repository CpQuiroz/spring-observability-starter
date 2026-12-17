package io.github.cpquiroz.observability.aop;

import java.util.Locale;
import java.util.Set;

/**
 * Politica default aplicada por {@link AspectoProcesoObservado} a los {@link ObservedField}. Su
 * criterio: los nombres tipicos de credenciales, cookies, tokens y payloads no deben aparecer
 * como campos observados por accidente.
 *
 * <p>Rechaza (case-insensitive): {@code authorization}, {@code cookie}, {@code set-cookie},
 * {@code password}, {@code contrasena}, {@code contraseña}, {@code secret}, {@code token},
 * {@code access-token}, {@code refresh-token}, {@code api-key}, {@code payload}, {@code body}.
 *
 * <p>Un consumer que necesita agregar o quitar nombres a la lista puede exponer su propia
 * implementacion de {@link PoliticaCamposObservabilidad} como bean. El autoconfig del aspect
 * respeta el bean personalizado y no registra este default.
 *
 * <p>La normalizacion de valor por default hace {@code trim()}.
 */
public final class PoliticaCamposObservabilidadPredeterminada
    implements PoliticaCamposObservabilidad {

  private static final Set<String> NOMBRES_RESTRINGIDOS =
      Set.of(
          "authorization",
          "cookie",
          "set-cookie",
          "password",
          "contrasena",
          "contraseña",
          "secret",
          "token",
          "access-token",
          "refresh-token",
          "api-key",
          "payload",
          "body");

  @Override
  public void validarNombre(String nombre) {
    String normalizado = nombre.toLowerCase(Locale.ROOT);
    if (NOMBRES_RESTRINGIDOS.contains(normalizado)) {
      throw new IllegalStateException(
          "El campo " + nombre + " no está permitido en observabilidad");
    }
  }

  @Override
  public String normalizarValor(String nombre, String valor) {
    return valor == null ? null : valor.trim();
  }
}
