package io.github.cpquiroz.observability.contexto;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Punto de entrada de observabilidad para procesos que no llegan por HTTP ni por mensajeria:
 * jobs de Cloud Scheduler, metodos {@code @Scheduled}, triggers de Eventarc/GCS,
 * {@code CommandLineRunner}.
 *
 * <p>Es el tercer adaptador de entrada del starter, equivalente a
 * {@code FiltroContextoObservabilidadHttp} y a
 * {@code PropagadorMensajeriaObservabilidad.abrirContexto(...)}: aplica la misma politica de
 * autogeneracion y sanitizacion, leyendo los nombres y prefijos del {@link CatalogoCabeceras}
 * en vez de hardcodearlos.
 *
 * <p>Dos escenarios:
 *
 * <pre>{@code
 * // El proceso nace aqui: se acuna una correlacion nueva.
 * try (var alcance = iniciador.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
 *     proceso.ejecutar();
 * }
 *
 * // El proceso continua una transaccion que empezo en otro sistema (dag_run.conf de
 * // Composer, metadata del objeto GCS, atributo del evento): se hereda la correlacion.
 * try (var alcance = iniciador.continuar(correlacionRecibida, "PROCESO_ARCHIVO_GCS")) {
 *     proceso.ejecutar(archivo);
 * }
 * }</pre>
 *
 * <p>Heredar cuando corresponde es lo que mantiene viva la traza end-to-end: un job que acuna
 * un identificador nuevo teniendo uno valido a mano corta el rastro justo en el salto entre
 * sistemas, que es el que mas importa auditar.
 *
 * <p>El {@link AlcanceObservabilidad} devuelto restaura el MDC al cerrarse y es obligatorio
 * usarlo con {@code try-with-resources}.
 */
public final class IniciadorContextoObservabilidad {

  private final CatalogoCabeceras catalogo;

  public IniciadorContextoObservabilidad(CatalogoCabeceras catalogo) {
    this.catalogo = catalogo;
  }

  /**
   * Abre un contexto para un proceso que nace en esta aplicacion, acunando una correlacion
   * nueva con el prefijo configurado en el catalogo.
   *
   * @param idEvento categoria funcional del proceso (por ejemplo {@code "CARGA_DIARIA_ARCHIVOS"}).
   *     Debe cumplir el patron declarado para la cabecera de evento. Puede ser null o vacio
   *     si el proceso no declara evento.
   * @return alcance que restaura el MDC al cerrarse. Nunca es null.
   * @throws IllegalArgumentException si {@code idEvento} no cumple el patron del catalogo.
   */
  public AlcanceObservabilidad abrirNuevo(String idEvento) {
    return abrir(null, idEvento);
  }

  /**
   * Abre un contexto continuando una transaccion que empezo fuera de esta aplicacion.
   *
   * <p>Si {@code correlacionRecibida} no cumple el patron del catalogo, se descarta y se
   * autogenera una nueva — misma politica de sanitizacion que el filtro HTTP y el propagador
   * de mensajeria: la capa de observabilidad jamas rechaza el trabajo por un valor invalido.
   *
   * @param correlacionRecibida valor de correlacion que trae el disparador. Puede ser null.
   * @param idEvento categoria funcional del proceso. Puede ser null o vacio.
   * @return alcance que restaura el MDC al cerrarse. Nunca es null.
   * @throws IllegalArgumentException si {@code idEvento} no cumple el patron del catalogo.
   */
  public AlcanceObservabilidad continuar(String correlacionRecibida, String idEvento) {
    return abrir(correlacionRecibida, idEvento);
  }

  private AlcanceObservabilidad abrir(String correlacionRecibida, String idEvento) {
    Map<String, String> atributos = new LinkedHashMap<>();
    catalogo.correlacion().ifPresent(def -> agregarCorrelacion(atributos, def, correlacionRecibida));
    catalogo.evento().ifPresent(def -> agregarEvento(atributos, def, idEvento));
    return ContextoObservabilidad.abrir(atributos);
  }

  private void agregarCorrelacion(
      Map<String, String> atributos, DefinicionCabecera definicion, String recibida) {
    String valor =
        definicion.esValido(recibida) ? recibida.trim() : catalogo.autogenerar(definicion.nombre());
    if (valor != null && !valor.isBlank()) {
      atributos.put(definicion.nombre(), definicion.enmascararParaMdc(valor));
    }
  }

  /**
   * El idEvento es una constante del codigo, no un dato externo: un valor que no cumple el
   * patron es un error de programacion y falla rapido, a diferencia de la correlacion recibida
   * que se sanitiza en silencio.
   */
  private void agregarEvento(
      Map<String, String> atributos, DefinicionCabecera definicion, String idEvento) {
    if (idEvento == null || idEvento.isBlank()) {
      return;
    }
    String valor = idEvento.trim();
    if (!definicion.esValido(valor)) {
      throw new IllegalArgumentException(
          "idEvento invalido para "
              + definicion.nombre()
              + ": '"
              + valor
              + "'. Debe cumplir el patron declarado en el catalogo de cabeceras.");
    }
    atributos.put(definicion.nombre(), definicion.enmascararParaMdc(valor));
  }

  /**
   * Nombre de la cabecera de correlacion segun el catalogo, para consumers que necesitan
   * leerla o adjuntarla sin hardcodear el literal.
   */
  public Optional<String> nombreCabeceraCorrelacion() {
    return catalogo.correlacion().map(DefinicionCabecera::nombre);
  }
}
