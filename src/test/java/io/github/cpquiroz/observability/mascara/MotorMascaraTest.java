package io.github.cpquiroz.observability.mascara;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("MotorMascara aplica los patterns de PII configurados con enmascarado parcial")
class MotorMascaraTest {

  @Test
  @DisplayName("Devuelve el valor sin modificar cuando el motor se construye vacío")
  void devuelveValorOriginalCuandoNoHayPatterns() {
    MotorMascara motor = MotorMascara.vacio("*****");

    assertThat(motor.enmascarar("cualquier-valor")).isEqualTo("cualquier-valor");
    assertThat(motor.vacio()).isTrue();
  }

  @Test
  @DisplayName("Enmascara solo el tramo que matchea y conserva el resto del mensaje")
  void enmascaraSoloElTramoQueMatchea() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.RUT_CHILENO.patron()), "*****");

    assertThat(motor.enmascarar("El rut es 12.345.678-9 gracias"))
        .isEqualTo("El rut es ***** gracias");
    assertThat(motor.enmascarar("sin rut aqui")).isEqualTo("sin rut aqui");
  }

  @Test
  @DisplayName("Enmascara emails detectados por el bundle EMAIL dentro del texto")
  void detectaEmailConBundle() {
    MotorMascara motor = new MotorMascara(List.of(BundleMascara.EMAIL.patron()), "*****");

    assertThat(motor.enmascarar("contactar a juan@empresa.cl por email"))
        .isEqualTo("contactar a ***** por email");
    assertThat(motor.enmascarar("solo texto")).isEqualTo("solo texto");
  }

  @Test
  @DisplayName("Enmascara tarjetas con prefijo de emisor conocido, con y sin separadores")
  void detectaTarjetaConBundle() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.TARJETA_CREDITO.patron()), "*****");

    assertThat(motor.enmascarar("4111 1111 1111 1111")).isEqualTo("*****");
    assertThat(motor.enmascarar("4111111111111111")).isEqualTo("*****");
    assertThat(motor.enmascarar("pago con 5500-1234-5678-9012 aprobado"))
        .isEqualTo("pago con ***** aprobado");
  }

  @Test
  @DisplayName("No enmascara corridas de dígitos sin prefijo de emisor: epoch en nanos e IDs quedan intactos")
  void noEnmascaraCorridasDeDigitosSinPrefijoDeEmisor() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.TARJETA_CREDITO.patron()), "*****");

    assertThat(motor.enmascarar("Proceso 1712345678901234 finalizado ok"))
        .isEqualTo("Proceso 1712345678901234 finalizado ok");
  }

  @Test
  @DisplayName("Enmascara móviles chilenos con o sin prefijo y fijos solo con prefijo +56")
  void detectaTelefonoChilenoConBundle() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.TELEFONO_CHILENO.patron()), "*****");

    assertThat(motor.enmascarar("+56 9 8765 4321")).isEqualTo("*****");
    assertThat(motor.enmascarar("987654321")).isEqualTo("*****");
    assertThat(motor.enmascarar("+56 2 2345 6789")).isEqualTo("*****");
  }

  @Test
  @DisplayName("No enmascara números de 8 dígitos sin prefijo: folios e IDs internos quedan intactos")
  void noEnmascaraNumerosDeOchoDigitosSinPrefijo() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.TELEFONO_CHILENO.patron()), "*****");

    assertThat(motor.enmascarar("folio 22345678 procesado")).isEqualTo("folio 22345678 procesado");
  }

  @Test
  @DisplayName("Retorna null cuando el valor de entrada es null")
  void manejaValorNull() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.EMAIL.patron()), "*****");

    assertThat(motor.enmascarar(null)).isNull();
  }

  @Test
  @DisplayName("Aplica todos los patterns: un valor con RUT y email queda con ambos tramos enmascarados")
  void aplicaTodosLosPatternsSobreElMismoValor() {
    MotorMascara motor =
        new MotorMascara(
            List.of(BundleMascara.RUT_CHILENO.patron(), BundleMascara.EMAIL.patron()),
            "*****");

    assertThat(motor.enmascarar("rut 12.345.678-9 mail juan@empresa.cl"))
        .isEqualTo("rut ***** mail *****");
    assertThat(motor.enmascarar("neutro")).isEqualTo("neutro");
  }

  @Test
  @DisplayName("Un reemplazo con símbolo $ se trata como literal, no como backreference")
  void reemplazoConSimboloDolarEsLiteral() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.EMAIL.patron()), "$$oculto$$");

    assertThat(motor.enmascarar("juan@empresa.cl")).isEqualTo("$$oculto$$");
  }

  @Test
  @DisplayName("compilarYAgregar ignora regex vacíos, null o solo espacios")
  void compilarYAgregarSaltaRegexVacio() {
    List<Pattern> patterns = new ArrayList<>();

    MotorMascara.compilarYAgregar(patterns, "", "test");
    MotorMascara.compilarYAgregar(patterns, null, "test");
    MotorMascara.compilarYAgregar(patterns, "  ", "test");

    assertThat(patterns).isEmpty();
  }

  @Test
  @DisplayName("compilarYAgregar lanza IllegalArgumentException con el nombre de la property al fallar el regex")
  void compilarYAgregarLanzaConContextoSiRegexInvalido() {
    List<Pattern> patterns = new ArrayList<>();

    assertThatThrownBy(() -> MotorMascara.compilarYAgregar(patterns, "[invalido", "mi.property"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("mi.property");
  }

  @Test
  @DisplayName("Usa el string de reemplazo configurado para sustituir los matches")
  void reemplazoDevuelveElStringConfigurado() {
    MotorMascara motor =
        new MotorMascara(List.of(BundleMascara.EMAIL.patron()), "REDACTED");

    assertThat(motor.reemplazo()).isEqualTo("REDACTED");
    assertThat(motor.enmascarar("juan@empresa.cl")).isEqualTo("REDACTED");
  }
}
