package io.github.cpquiroz.ejemplo.srv;

/**
 * Excepcion de negocio del escenario de error. El handler del starter la reporta en
 * {@code observed-process-error} con el primer frame de codigo de aplicacion como origen —
 * saltando los frames de Spring, AspectJ y del propio starter.
 */
public class ProcesoRechazadoException extends RuntimeException {

  public ProcesoRechazadoException(String mensaje) {
    super(mensaje);
  }
}
