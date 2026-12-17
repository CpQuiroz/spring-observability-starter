package io.github.cpquiroz.observability.aop;

/**
 * Toggle tri-estado para los eventos de log de {@link ObservedProcess}. El tri-estado permite
 * que el override local de la anotacion pueda tanto apagar como <b>encender</b> un evento
 * apagado globalmente — un boolean solo puede apagar. Semantica heredada de los toggles
 * {@code onCall/onReturn/onException} de la libreria {@code logged}.
 */
public enum ToggleLog {
  /** Hereda el comportamiento global (property para start; encendido para end y error). */
  DEFAULT,
  /** Emite el evento aunque el global lo apague. */
  ON,
  /** No emite el evento aunque el global lo encienda. */
  OFF;

  /** Resuelve el efectivo: el local gana cuando no es {@link #DEFAULT}. */
  public boolean resolver(boolean global) {
    return switch (this) {
      case DEFAULT -> global;
      case ON -> true;
      case OFF -> false;
    };
  }
}
