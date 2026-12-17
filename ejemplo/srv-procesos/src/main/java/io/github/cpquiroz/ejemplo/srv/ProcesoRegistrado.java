package io.github.cpquiroz.ejemplo.srv;

/** Resultado del registro. El {@code estado} viaja a la metrica via {@code #result}. */
public record ProcesoRegistrado(String idProceso, String estado) {}
