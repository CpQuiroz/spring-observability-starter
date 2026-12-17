package io.github.cpquiroz.ejemplo.srv;

/** Encargo que llega desde el borde. */
public record RegistroRequest(
    String folio, String institucion, long montoImponible, String escenario) {}
