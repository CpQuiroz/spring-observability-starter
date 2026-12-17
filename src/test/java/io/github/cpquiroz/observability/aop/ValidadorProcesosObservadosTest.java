package io.github.cpquiroz.observability.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;

@DisplayName("ValidadorProcesosObservados detecta anotaciones que Spring AOP no puede interceptar")
class ValidadorProcesosObservadosTest {

  @Test
  @DisplayName("En modo FAIL aborta el arranque cuando @ObservedProcess está sobre un método privado")
  void modoFailAbortaConMetodoPrivado() {
    ValidadorProcesosObservados validador =
        new ValidadorProcesosObservados(ValidadorProcesosObservados.Modo.FAIL);

    assertThatThrownBy(
            () -> validador.postProcessAfterInitialization(new ConMetodoPrivado(), "bean"))
        .isInstanceOf(BeanCreationException.class)
        .hasMessageContaining("no sera interceptado")
        .hasMessageContaining("private");
  }

  @Test
  @DisplayName("En modo FAIL aborta con métodos static o final anotados")
  void modoFailAbortaConStaticYFinal() {
    ValidadorProcesosObservados validador =
        new ValidadorProcesosObservados(ValidadorProcesosObservados.Modo.FAIL);

    assertThatThrownBy(
            () -> validador.postProcessAfterInitialization(new ConMetodoEstatico(), "bean"))
        .isInstanceOf(BeanCreationException.class)
        .hasMessageContaining("static");
    assertThatThrownBy(() -> validador.postProcessAfterInitialization(new ConMetodoFinal(), "bean"))
        .isInstanceOf(BeanCreationException.class)
        .hasMessageContaining("final");
  }

  @Test
  @DisplayName("No reclama por métodos públicos interceptables ni en modo FAIL")
  void noReclamaPorMetodosPublicos() {
    ValidadorProcesosObservados validador =
        new ValidadorProcesosObservados(ValidadorProcesosObservados.Modo.FAIL);

    assertThatCode(() -> validador.postProcessAfterInitialization(new ConMetodoPublico(), "bean"))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("En modo OFF no valida nada, incluso con un método privado anotado")
  void modoOffNoValida() {
    ValidadorProcesosObservados validador =
        new ValidadorProcesosObservados(ValidadorProcesosObservados.Modo.OFF);

    assertThatCode(() -> validador.postProcessAfterInitialization(new ConMetodoPrivado(), "bean"))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("Interpreta la property con tolerancia: valores desconocidos o vacíos caen en WARN")
  void parseoDeModoTolerante() {
    assertThat(ValidadorProcesosObservados.Modo.desde("fail"))
        .isEqualTo(ValidadorProcesosObservados.Modo.FAIL);
    assertThat(ValidadorProcesosObservados.Modo.desde("OFF"))
        .isEqualTo(ValidadorProcesosObservados.Modo.OFF);
    assertThat(ValidadorProcesosObservados.Modo.desde(null))
        .isEqualTo(ValidadorProcesosObservados.Modo.WARN);
    assertThat(ValidadorProcesosObservados.Modo.desde("cualquier-cosa"))
        .isEqualTo(ValidadorProcesosObservados.Modo.WARN);
  }

  @SuppressWarnings("unused")
  static class ConMetodoPrivado {
    @ObservedProcess(operacion = "PRIVADA")
    private void ejecutar() {}
  }

  @SuppressWarnings("unused")
  static class ConMetodoEstatico {
    @ObservedProcess(operacion = "ESTATICA")
    public static void ejecutar() {}
  }

  static class ConMetodoFinal {
    @ObservedProcess(operacion = "FINAL")
    public final void ejecutar() {}
  }

  static class ConMetodoPublico {
    @ObservedProcess(operacion = "PUBLICA")
    public void ejecutar() {}
  }
}
