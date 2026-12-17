package io.github.cpquiroz.observability.logback;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.core.Appender;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Verifica la matriz de perfiles del {@code logback-spring.xml} default. Los perfiles de Spring
 * son ambientes: {@code local} = consola humana sola; cualquier otro ({@code dev}, {@code qa},
 * {@code prod}) = consola humana + OTLP.
 */
@DisplayName("logback-spring.xml del starter monta appenders segun la matriz de dos filas")
class LogbackConfigTest {

  @AfterEach
  void resetearLoggerContext() {
    LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
    ctx.stop();
    ctx.reset();
  }

  @Test
  @DisplayName("Perfil local: registra PLATAFORMA_CONSOLE_HUMANA sola, sin OTLP")
  void perfilLocalRegistraSoloConsolaHumana() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run(
                "--spring.main.web-application-type=none",
                "--spring.profiles.active=local")) {
      Set<String> nombres = nombresDeAppendersDelRoot();
      assertThat(nombres).containsExactly("PLATAFORMA_CONSOLE_HUMANA");
    }
  }

  @Test
  @DisplayName("Perfil de ambiente desplegado (dev/qa/prod): registra PLATAFORMA_CONSOLE_HUMANA y PLATAFORMA_OTLP")
  void perfilDesplegadoRegistraConsolaHumanaYOtlp() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run("--spring.main.web-application-type=none", "--spring.profiles.active=qa")) {
      Set<String> nombres = nombresDeAppendersDelRoot();
      assertThat(nombres).containsExactlyInAnyOrder("PLATAFORMA_CONSOLE_HUMANA", "PLATAFORMA_OTLP");
    }
  }

  @Test
  @DisplayName("Sin perfil explicito aplica la fila !local: consola humana + OTLP")
  void sinPerfilExplicitoAplicaFilaDesplegada() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class).run("--spring.main.web-application-type=none")) {
      Set<String> nombres = nombresDeAppendersDelRoot();
      assertThat(nombres).containsExactlyInAnyOrder("PLATAFORMA_CONSOLE_HUMANA", "PLATAFORMA_OTLP");
    }
  }

  @Test
  @DisplayName("Los appenders publicos son AsyncAppender con queue de 8192 y bloqueante por default")
  void appendersPublicosSonAsincronos() {
    try (ConfigurableApplicationContext ctx =
        new SpringApplication(App.class)
            .run(
                "--spring.main.web-application-type=none",
                "--spring.profiles.active=local")) {
      for (Appender<?> a : appendersDelRoot()) {
        assertThat(a).isInstanceOf(AsyncAppender.class);
        AsyncAppender async = (AsyncAppender) a;
        assertThat(async.getQueueSize()).isEqualTo(8192);
        assertThat(async.getDiscardingThreshold()).isZero();
        assertThat(async.isNeverBlock()).isFalse();
      }
    }
  }

  private static Set<String> nombresDeAppendersDelRoot() {
    return appendersDelRoot().stream().map(Appender::getName).collect(Collectors.toSet());
  }

  private static List<Appender<?>> appendersDelRoot() {
    LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
    Logger root = ctx.getLogger(Logger.ROOT_LOGGER_NAME);
    List<Appender<?>> result = new ArrayList<>();
    Iterator<Appender<ch.qos.logback.classic.spi.ILoggingEvent>> it = root.iteratorForAppenders();
    while (it.hasNext()) result.add(it.next());
    return result;
  }

  @SpringBootApplication
  static class App {}
}
