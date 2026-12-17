package io.github.cpquiroz.ejemplo.api;

/** Respuesta del borde: identificador del proceso que quedo registrado y su estado. */
public record CotizacionAceptada(String folio, String idProceso, String estado) {}
