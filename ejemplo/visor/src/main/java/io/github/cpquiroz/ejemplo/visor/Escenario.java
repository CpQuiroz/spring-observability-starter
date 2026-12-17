package io.github.cpquiroz.ejemplo.visor;

/**
 * Los casos que el ejemplo sabe disparar. Cada uno existe para mostrar una capacidad concreta
 * del starter, y el texto es lo que se lee en el boton y en la explicacion de la pagina.
 */
public enum Escenario {
  FELIZ(
      "feliz",
      "Caso feliz",
      "Una cotizacion normal. Mira el waterfall: el span de srv-procesos cuelga del span de"
          + " api-cotizaciones, y el traceId es el mismo en los logs de los dos servicios."),
  LENTO(
      "lento",
      "Operacion lenta",
      "srv-procesos declara warnSobreMs = 300 y tarda mas que eso. El evento"
          + " observed-process-end sale en WARN con el par thresholdMs, sin un solo if en el"
          + " codigo de negocio."),
  ERROR(
      "error",
      "Con error",
      "El proceso se rechaza. El evento observed-process-error trae error.type y el origen"
          + " apuntando a la linea real de RegistrarProceso, no a un frame de Spring."),
  PII(
      "pii",
      "Con dato personal",
      "El RUT del cliente esta anotado con @PII en el DTO. Busca el campo rutCliente en los"
          + " logs: sale enmascarado sin que el codigo de negocio haga nada."),
  CARDINALIDAD(
      "cardinalidad",
      "Cardinalidad",
      "srv-procesos intenta registrar una metrica usando el folio como tag. El guardrail lo"
          + " remueve y avisa: sin el, cada folio crearia una serie temporal nueva.");

  private final String clave;
  private final String titulo;
  private final String explicacion;

  Escenario(String clave, String titulo, String explicacion) {
    this.clave = clave;
    this.titulo = titulo;
    this.explicacion = explicacion;
  }

  public String clave() {
    return clave;
  }

  public String titulo() {
    return titulo;
  }

  public String explicacion() {
    return explicacion;
  }

  public static Escenario desde(String clave) {
    for (Escenario escenario : values()) {
      if (escenario.clave.equalsIgnoreCase(clave)) {
        return escenario;
      }
    }
    return FELIZ;
  }
}
