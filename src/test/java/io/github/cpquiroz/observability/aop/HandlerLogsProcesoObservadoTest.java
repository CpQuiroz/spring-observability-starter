package io.github.cpquiroz.observability.aop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("HandlerLogsProcesoObservado resuelve el frame de aplicación y filtra observaciones propias")
class HandlerLogsProcesoObservadoTest {

  @Test
  @DisplayName("Salta frames de JDK, reflection, AOP y AspectJ para devolver el primer frame de negocio")
  void primerFrameDeAplicacionSaltaJdkYFramework() {
    RuntimeException error = crearExcepcionConStackDeAplicacion();

    StackTraceElement origen = HandlerLogsProcesoObservado.primerFrameDeAplicacion(error);

    assertThat(origen.getClassName()).isEqualTo("com.miempresa.negocio.ServicioReal");
    assertThat(origen.getMethodName()).isEqualTo("ejecutar");
    assertThat(origen.getLineNumber()).isEqualTo(42);
  }

  @Test
  @DisplayName("Salta los frames del propio starter io.github.cpquiroz.observability.aop antes de decidir el origen")
  void primerFrameDeAplicacionSaltaFramesDelPropioStarter() {
    RuntimeException error = new RuntimeException("boom");
    error.setStackTrace(
        new StackTraceElement[] {
          new StackTraceElement("io.github.cpquiroz.observability.aop.AspectoProcesoObservado", "observar", "AspectoProcesoObservado.java", 60),
          new StackTraceElement("com.miempresa.pago.CasoDeUso", "procesar", "CasoDeUso.java", 15),
          new StackTraceElement("org.springframework.web.servlet.DispatcherServlet", "doService", "DispatcherServlet.java", 1000)
        });

    StackTraceElement origen = HandlerLogsProcesoObservado.primerFrameDeAplicacion(error);

    assertThat(origen.getClassName()).isEqualTo("com.miempresa.pago.CasoDeUso");
  }

  @Test
  @DisplayName("Devuelve el primer frame del stack cuando ninguno pertenece a código de aplicación")
  void primerFrameDeAplicacionDevuelvePrimeroCuandoTodoEsFramework() {
    RuntimeException error = new RuntimeException("boom");
    error.setStackTrace(
        new StackTraceElement[] {
          new StackTraceElement("java.util.Optional", "orElseThrow", "Optional.java", 377),
          new StackTraceElement("org.springframework.beans.BeanUtils", "instantiateClass", "BeanUtils.java", 100)
        });

    StackTraceElement origen = HandlerLogsProcesoObservado.primerFrameDeAplicacion(error);

    assertThat(origen.getClassName()).isEqualTo("java.util.Optional");
  }

  @Test
  @DisplayName("Retorna un frame ficticio 'desconocido' cuando el stack trace está vacío")
  void primerFrameDeAplicacionMantieneUnaFilaValidaConStackVacio() {
    RuntimeException error = new RuntimeException("boom");
    error.setStackTrace(new StackTraceElement[] {});

    StackTraceElement origen = HandlerLogsProcesoObservado.primerFrameDeAplicacion(error);

    assertThat(origen.getClassName()).isEqualTo("desconocido");
  }

  @Test
  @DisplayName("Retorna un frame ficticio 'desconocido' cuando la excepción es null")
  void primerFrameDeAplicacionMantieneUnaFilaValidaConNull() {
    StackTraceElement origen = HandlerLogsProcesoObservado.primerFrameDeAplicacion(null);

    assertThat(origen.getClassName()).isEqualTo("desconocido");
  }

  @Test
  @DisplayName("supportsContext acepta solo ContextoProcesoObservado con el nombre de observación esperado")
  void supportsContextChequeaTipoYNombre() {
    HandlerLogsProcesoObservado handler = new HandlerLogsProcesoObservado();
    ContextoProcesoObservado ctxCorrecto =
        new ContextoProcesoObservado(String.class, "metodo", "OP", true, true, true, -1, Map.of());
    ctxCorrecto.setName(HandlerLogsProcesoObservado.NOMBRE_OBSERVATION);
    ContextoProcesoObservado ctxOtroNombre =
        new ContextoProcesoObservado(String.class, "metodo", "OP", true, true, true, -1, Map.of());
    ctxOtroNombre.setName("otro.nombre");

    assertThat(handler.supportsContext(ctxCorrecto)).isTrue();
    assertThat(handler.supportsContext(ctxOtroNombre)).isFalse();
    assertThat(handler.supportsContext(new io.micrometer.observation.Observation.Context()))
        .isFalse();
  }

  private static RuntimeException crearExcepcionConStackDeAplicacion() {
    RuntimeException error = new RuntimeException("boom");
    error.setStackTrace(
        new StackTraceElement[] {
          new StackTraceElement("java.util.HashMap", "get", "HashMap.java", 100),
          new StackTraceElement("jdk.internal.reflect.DirectMethodHandleAccessor", "invoke", "DirectMethodHandleAccessor.java", 103),
          new StackTraceElement("sun.reflect.NativeMethodAccessorImpl", "invoke0", "NativeMethodAccessorImpl.java", -1),
          new StackTraceElement("org.springframework.aop.framework.CglibAopProxy", "intercept", "CglibAopProxy.java", 728),
          new StackTraceElement("org.aspectj.lang.reflect.MethodSignature", "getMethod", "MethodSignature.java", 42),
          new StackTraceElement("io.github.cpquiroz.observability.aop.AspectoProcesoObservado", "observar", "AspectoProcesoObservado.java", 60),
          new StackTraceElement("com.miempresa.negocio.ServicioReal", "ejecutar", "ServicioReal.java", 42),
          new StackTraceElement("org.springframework.web.servlet.DispatcherServlet", "doService", "DispatcherServlet.java", 1000)
        });
    return error;
  }
}
