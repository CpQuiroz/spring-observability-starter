package io.github.cpquiroz.observability.propagacion;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.PropiedadesCabeceras;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapPropagator;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

@DisplayName("PropagadorMensajeriaObservabilidad crea y consume atributos de mensajes con cabeceras del catálogo y W3C")
class PropagadorMensajeriaObservabilidadTest {

  private static final String CORRELACION = "CORR-550e8400-e29b-41d4-a716-446655440000";
  private static final String EVENTO = "EMISION_ARCHIVO_EXTERNO";

  private final CatalogoCabeceras catalogo = new CatalogoCabeceras(new PropiedadesCabeceras());
  private final PropagadorMensajeriaObservabilidad propagador =
      new PropagadorMensajeriaObservabilidad(
          catalogo,
          TextMapPropagator.composite(
              W3CTraceContextPropagator.getInstance(), new PropagadorPlataformaTextMap(catalogo)));

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Genera atributos con cabeceras del catálogo y traceparent W3C sin copiar el MDC completo")
  @SuppressWarnings("try")
  void creaAtributosDeSalidaPlataformaYW3cSinCopiarElMdcCompleto() {
    MDC.put(CampoObservabilidad.CORRELACION_ID, CORRELACION);
    MDC.put(CampoObservabilidad.ID_EVENTO, EVENTO);
    MDC.put("X-ID-ARCHIVO", "NO-PROPAGAR");
    SpanContext spanContext =
        SpanContext.create(
            "0af7651916cd43dd8448eb211c80319c",
            "b7ad6b7169203331",
            TraceFlags.getSampled(),
            TraceState.getDefault());

    try (Scope ignored = Context.current().with(Span.wrap(spanContext)).makeCurrent()) {
      Map<String, String> atributos = propagador.atributosSalida();

      assertThat(atributos)
          .containsEntry(CampoObservabilidad.CORRELACION_ID, CORRELACION)
          .containsEntry(CampoObservabilidad.ID_EVENTO, EVENTO)
          .containsKey("traceparent")
          .doesNotContainKey("X-ID-ARCHIVO");
    }
  }

  @Test
  @DisplayName("Al abrir contexto restaura MDC y traza desde los atributos y limpia todo al cerrarlo")
  @SuppressWarnings("try")
  void restauraMdcYTrazaAlConsumirMensaje() {
    Map<String, String> atributos =
        Map.of(
            CampoObservabilidad.CORRELACION_ID,
            CORRELACION,
            CampoObservabilidad.ID_EVENTO,
            EVENTO,
            "traceparent",
            "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

    try (var ignored = propagador.abrirContexto(atributos)) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).isEqualTo(CORRELACION);
      assertThat(Span.current().getSpanContext().getTraceId())
          .isEqualTo("0af7651916cd43dd8448eb211c80319c");
    }

    assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
  }

  @Test
  @DisplayName("Autogenera la correlación cuando el mensaje llega sin ella, igual que el filtro HTTP")
  @SuppressWarnings("try")
  void autogeneraCorrelacionCuandoElMensajeNoLaTrae() {
    try (var ignored = propagador.abrirContexto(Map.of())) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).startsWith("CORR-");
    }
  }

  @Test
  @DisplayName("No escribe al MDC una cabecera sin autogeneración que el mensaje no trae, y no rechaza el mensaje")
  void ignoraCabeceraAusenteSinAutogeneracion() {
    try (var ignored = propagador.abrirContexto(Map.of())) {
      assertThat(MDC.get(CampoObservabilidad.ID_EVENTO)).isNull();
    }
  }
}
