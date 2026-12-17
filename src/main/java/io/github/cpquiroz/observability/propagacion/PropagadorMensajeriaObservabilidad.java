package io.github.cpquiroz.observability.propagacion;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import io.github.cpquiroz.observability.contexto.AlcanceObservabilidad;
import io.github.cpquiroz.observability.contexto.ContextoObservabilidad;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Utilidad para consumers de mensajeria que quieren propagar contexto del catalogo y W3C sin conocer los
 * detalles de {@link TextMapPropagator}.
 *
 * <p>Es, junto con el filtro HTTP, uno de los dos puntos de entrada donde se autogeneran
 * cabeceras: un mensaje entrante sin una cabecera con autogeneracion configurada recibe un valor
 * nuevo, igual que un request HTTP sin ella. La capa de observabilidad nunca rechaza mensajes.
 */
public final class PropagadorMensajeriaObservabilidad {

  private static final TextMapGetter<Map<String, String>> GETTER = new GetterAtributos();

  private final CatalogoCabeceras catalogo;
  private final TextMapPropagator propagadorCompuesto;

  /**
   * @param catalogo fuente de las cabeceras del catalogo y sus reglas de autogeneracion.
   * @param propagadorCompuesto propagador OpenTelemetry (usualmente
   *     {@code TextMapPropagator.composite(W3CTraceContextPropagator, PropagadorPlataformaTextMap)}).
   *     El {@code PropagacionMensajeriaAutoConfiguration} del starter lo compone automatico
   *     cuando el consumer no lo declara a mano.
   */
  public PropagadorMensajeriaObservabilidad(
      CatalogoCabeceras catalogo, TextMapPropagator propagadorCompuesto) {
    this.catalogo = catalogo;
    this.propagadorCompuesto = propagadorCompuesto;
  }

  /**
   * Construye el mapa de atributos que un productor de mensajes agrega al mensaje saliente.
   * Incluye las cabeceras propagables del catalogo con los valores actuales del MDC y las
   * cabeceras W3C {@code traceparent}/{@code tracestate} del trace context activo.
   *
   * <pre>{@code
   * PubsubMessage.newBuilder()
   *     .setData(payload)
   *     .putAllAttributes(propagador.atributosSalida())
   *     .build();
   * }</pre>
   */
  public Map<String, String> atributosSalida() {
    Map<String, String> atributos = new LinkedHashMap<>();
    propagadorCompuesto.inject(Context.current(), atributos, Map::put);
    return Map.copyOf(atributos);
  }

  /**
   * Abre el contexto de un mensaje entrante y devuelve un alcance para restaurar al terminar.
   *
   * <p>Escribe al MDC las cabeceras del catalogo con valor valido; una cabecera ausente o
   * invalida con autogeneracion configurada recibe un valor nuevo (mismo comportamiento que el
   * filtro HTTP). Extrae el trace context W3C y lo activa como current.
   *
   * <p>Debe usarse con {@code try-with-resources}:
   *
   * <pre>{@code
   * try (var alcance = propagador.abrirContexto(mensaje.getAttributesMap())) {
   *     procesar(mensaje);
   * }
   * }</pre>
   */
  @SuppressWarnings("PMD.CloseResource")
  public AlcanceObservabilidad abrirContexto(Map<String, String> atributos) {
    Objects.requireNonNull(atributos, "atributos");
    Map<String, String> aplicar = new LinkedHashMap<>();
    for (DefinicionCabecera definicion : catalogo.todas()) {
      String recibido = atributos.get(definicion.nombre());
      if (definicion.esValido(recibido)) {
        aplicar.put(definicion.nombre(), definicion.enmascararParaMdc(recibido.trim()));
      } else if (definicion.tieneAutogeneracion()) {
        aplicar.put(
            definicion.nombre(),
            definicion.enmascararParaMdc(catalogo.autogenerar(definicion.nombre())));
      }
    }
    Context contextoExtraido = propagadorCompuesto.extract(Context.current(), atributos, GETTER);
    Scope scope = contextoExtraido.makeCurrent();
    try {
      AlcanceObservabilidad alcanceMdc = ContextoObservabilidad.abrir(aplicar);
      return () -> cerrar(alcanceMdc, scope);
    } catch (RuntimeException error) {
      scope.close();
      throw error;
    }
  }

  private static void cerrar(AlcanceObservabilidad alcanceMdc, Scope scope) {
    try {
      alcanceMdc.close();
    } finally {
      scope.close();
    }
  }

  private static final class GetterAtributos implements TextMapGetter<Map<String, String>> {

    @Override
    public Iterable<String> keys(Map<String, String> carrier) {
      return carrier.keySet();
    }

    @Override
    public String get(Map<String, String> carrier, String key) {
      return carrier == null ? null : carrier.get(key);
    }
  }
}
