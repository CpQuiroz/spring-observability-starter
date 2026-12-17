package io.github.cpquiroz.ejemplo.api;

/** Cuerpo que viaja a srv-procesos. Sin datos personales: el RUT no cruza el limite. */
public record RegistroProcesoRequest(
    String folio, String institucion, long montoImponible, String escenario) {}
