package io.github.cpquiroz.observability;

/**
 * Constantes de las dos cabeceras core que el starter trae por default en el catalogo. Son las
 * cabeceras comunes a todo el ecosistema.
 *
 * <p>Como los valores son {@code public static final String}, sirven como constantes de
 * compilacion en atributos de anotaciones:
 *
 * <pre>{@code
 * @ObservedField(name = CampoObservabilidad.CORRELACION_ID, expression = "...")
 * }</pre>
 *
 * <p>Cabeceras adicionales especificas de un servicio no viven aca. Se declaran en el
 * {@code application.yaml} bajo {@code plataforma.observabilidad.cabeceras.adicionales} y el catalogo
 * las carga en runtime. Un consumer con muchas cabeceras propias suele definir sus propias
 * constantes locales en una clase del servicio.
 */
public final class CampoObservabilidad {

  /** Cabecera de correlacion end-to-end. Se autogenera con formato {@code CORR-<UUID>}. */
  public static final String CORRELACION_ID = "X-CORRELACION-ID";

  /** Cabecera de identificador de evento de negocio. Formato {@code UPPER_SNAKE_CASE}. */
  public static final String ID_EVENTO = "X-ID-EVENTO";

  private CampoObservabilidad() {}
}
