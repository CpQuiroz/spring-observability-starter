package io.github.cpquiroz.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("CampoObservabilidad expone las constantes de nombre de las cabeceras core")
class CampoObservabilidadTest {

  @Test
  @DisplayName("Retorna los nombres canónicos X-CORRELACION-ID y X-ID-EVENTO como constantes públicas")
  void exponeConstantesDeCabecerasCore() {
    assertThat(CampoObservabilidad.CORRELACION_ID).isEqualTo("X-CORRELACION-ID");
    assertThat(CampoObservabilidad.ID_EVENTO).isEqualTo("X-ID-EVENTO");
  }
}
