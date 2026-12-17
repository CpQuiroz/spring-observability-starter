package io.github.cpquiroz.observability.cabeceras;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("MascaraCabecera aplica reemplazos completos o regex parciales sobre valores de cabeceras")
class MascaraCabeceraTest {

  @Test
  @DisplayName("Devuelve el valor original y se reporta como inactiva cuando se construye con sinMascara()")
  void sinMascaraDevuelveValorOriginal() {
    MascaraCabecera mascara = MascaraCabecera.sinMascara();

    assertThat(mascara.aplicar("valor-original")).isEqualTo("valor-original");
    assertThat(mascara.activa()).isFalse();
  }

  @Test
  @DisplayName("Reemplaza el valor completo por el string configurado cuando no hay patrón")
  void reemplazoCompletoCuandoNoHayPatron() {
    MascaraCabecera mascara = new MascaraCabecera(true, null, "*****");

    assertThat(mascara.aplicar("12345678-9")).isEqualTo("*****");
  }

  @Test
  @DisplayName("Conserva los grupos capturados del patrón al aplicar el reemplazo con backreferences")
  void reemplazoPorRegexConservaGruposCapturados() {
    Pattern patron = Pattern.compile("^(\\d{4}).*(\\d{4})$");
    MascaraCabecera mascara = new MascaraCabecera(true, patron, "$1********$2");

    assertThat(mascara.aplicar("4111111111111111")).isEqualTo("4111********1111");
  }

  @Test
  @DisplayName("Retorna null cuando el valor de entrada es null")
  void devuelveValorOriginalCuandoValorEsNull() {
    MascaraCabecera mascara = new MascaraCabecera(true, null, "*****");

    assertThat(mascara.aplicar(null)).isNull();
  }

  @Test
  @DisplayName("Usa el reemplazo default ***** cuando no se configura ninguno")
  void reemplazoDefaultCuandoNoSeConfigura() {
    MascaraCabecera mascara = new MascaraCabecera(true, null, null);

    assertThat(mascara.aplicar("cualquier-valor")).isEqualTo("*****");
  }
}
