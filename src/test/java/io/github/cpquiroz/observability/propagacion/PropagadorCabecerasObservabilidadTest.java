package io.github.cpquiroz.observability.propagacion;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.PropiedadesCabeceras;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

@DisplayName("PropagadorCabecerasObservabilidad expone solo las cabeceras propagables validadas del MDC")
class PropagadorCabecerasObservabilidadTest {

  private final PropagadorCabecerasObservabilidad propagador =
      new PropagadorCabecerasObservabilidad(new CatalogoCabeceras(new PropiedadesCabeceras()));

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Propaga solo las cabeceras del catálogo y descarta datos privados o Authorization del MDC")
  void propagaSoloCorrelacionYEvento() {
    MDC.put(
        CampoObservabilidad.CORRELACION_ID, "CORR-550e8400-e29b-41d4-a716-446655440000");
    MDC.put(CampoObservabilidad.ID_EVENTO, "EMISION_ARCHIVO_EXTERNO");
    MDC.put("X-ID-ARCHIVO", "archivo-privado");
    MDC.put("Authorization", "Bearer secreto");

    assertThat(propagador.cabecerasActuales())
        .containsExactlyEntriesOf(
            Map.of(
                CampoObservabilidad.CORRELACION_ID,
                "CORR-550e8400-e29b-41d4-a716-446655440000",
                CampoObservabilidad.ID_EVENTO,
                "EMISION_ARCHIVO_EXTERNO"));
  }

  @Test
  @DisplayName("Omite del mapa las cabeceras cuyo valor en el MDC está en blanco")
  void omiteValoresAusentesOVacios() {
    MDC.put(CampoObservabilidad.CORRELACION_ID, " ");

    assertThat(propagador.cabecerasActuales()).isEmpty();
  }

  @Test
  @DisplayName("Rechaza valores insertados directamente en el MDC que no cumplen el patrón o traen CRLF")
  void omiteValoresInvalidosAunqueHayanSidoInsertadosDirectamenteEnMdc() {
    MDC.put(CampoObservabilidad.CORRELACION_ID, "CORR-invalida");
    MDC.put(CampoObservabilidad.ID_EVENTO, "evento-invalido\r\ninyectado");

    assertThat(propagador.cabecerasActuales()).isEmpty();
  }
}
