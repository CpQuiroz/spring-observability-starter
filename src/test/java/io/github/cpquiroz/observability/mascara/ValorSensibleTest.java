package io.github.cpquiroz.observability.mascara;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ValorSensible enmascara el toString conservando el valor original y la igualdad")
class ValorSensibleTest {

  @Test
  @DisplayName("toString devuelve ***** para que el valor salga enmascarado en cualquier log")
  void toStringDevuelveElReemplazo() {
    assertThat(ValorSensible.of("12.345.678-9")).hasToString("*****");
    assertThat("rut=" + ValorSensible.of("12345678")).isEqualTo("rut=*****");
  }

  @Test
  @DisplayName("valorOriginal expone el valor crudo para código de instrumentación")
  void valorOriginalExponeElValorCrudo() {
    assertThat(ValorSensible.of("12.345.678-9").valorOriginal()).isEqualTo("12.345.678-9");
  }

  @Test
  @DisplayName("Dos wrappers del mismo valor son iguales entre sí y distintos de otros valores")
  void igualdadPorValorEnvuelto() {
    assertThat(ValorSensible.of("a"))
        .isEqualTo(ValorSensible.of("a"))
        .hasSameHashCodeAs(ValorSensible.of("a"))
        .isNotEqualTo(ValorSensible.of("b"));
  }

  @Test
  @DisplayName("Envuelve null sin lanzar y lo enmascara igual")
  void envuelveNullSinLanzar() {
    assertThat(ValorSensible.of(null)).hasToString("*****");
    assertThat(ValorSensible.of(null).valorOriginal()).isNull();
  }
}
