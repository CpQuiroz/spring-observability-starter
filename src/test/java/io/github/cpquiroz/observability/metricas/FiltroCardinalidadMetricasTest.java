package io.github.cpquiroz.observability.metricas;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("FiltroCardinalidadMetricas protege el backend de tags que son identificadores")
class FiltroCardinalidadMetricasTest {

  @Test
  @DisplayName("En modo sanitizar remueve el tag de alta cardinalidad y conserva la métrica")
  void sanitizarRemueveElTagYConservaLaMetrica() {
    SimpleMeterRegistry registry = registryCon(FiltroCardinalidadMetricas.Modo.SANITIZAR);

    Counter counter =
        Counter.builder("plataforma.archivos.descargados")
            .tag("origen", "PROVEEDOR_A")
            .tag("X-CORRELACION-ID", "CORR-550e8400-e29b-41d4-a716-446655440000")
            .register(registry);
    counter.increment();

    assertThat(registry.get("plataforma.archivos.descargados").counter().getId().getTags())
        .extracting(io.micrometer.core.instrument.Tag::getKey)
        .containsExactly("origen")
        .doesNotContain("X-CORRELACION-ID");
  }

  @Test
  @DisplayName("Detecta el identificador sin importar mayúsculas, guiones, puntos ni underscores")
  void detectaVariantesDeEscrituraDelMismoTag() {
    SimpleMeterRegistry registry = registryCon(FiltroCardinalidadMetricas.Modo.SANITIZAR);

    Counter.builder("plataforma.proceso.a").tag("correlacion_id", "x").register(registry);
    Counter.builder("plataforma.proceso.b").tag("correlacionId", "x").register(registry);
    Counter.builder("plataforma.proceso.c").tag("trace.id", "x").register(registry);
    Counter.builder("plataforma.proceso.d").tag("nombreArchivo", "x.zip").register(registry);

    assertThat(registry.get("plataforma.proceso.a").counter().getId().getTags()).isEmpty();
    assertThat(registry.get("plataforma.proceso.b").counter().getId().getTags()).isEmpty();
    assertThat(registry.get("plataforma.proceso.c").counter().getId().getTags()).isEmpty();
    assertThat(registry.get("plataforma.proceso.d").counter().getId().getTags()).isEmpty();
  }

  @Test
  @DisplayName("No toca los tags de baja cardinalidad legítimos")
  void conservaTagsLegitimos() {
    SimpleMeterRegistry registry = registryCon(FiltroCardinalidadMetricas.Modo.SANITIZAR);

    Counter.builder("plataforma.proceso.ejecutado")
        .tag("operation", "CARGA_DIARIA")
        .tag("outcome", "SUCCESS")
        .tag("institucion", "PROVEEDOR_A")
        .register(registry);

    assertThat(registry.get("plataforma.proceso.ejecutado").counter().getId().getTags())
        .extracting(io.micrometer.core.instrument.Tag::getKey)
        .containsExactlyInAnyOrder("operation", "outcome", "institucion");
  }

  @Test
  @DisplayName("En modo warn deja pasar el tag intacto para diagnosticar sin cambiar comportamiento")
  void modoWarnNoRemueveNada() {
    SimpleMeterRegistry registry = registryCon(FiltroCardinalidadMetricas.Modo.WARN);

    Counter.builder("plataforma.archivos.descargados").tag("rut", "12345678-9").register(registry);

    assertThat(registry.get("plataforma.archivos.descargados").counter().getId().getTags())
        .extracting(io.micrometer.core.instrument.Tag::getKey)
        .containsExactly("rut");
  }

  @Test
  @DisplayName("En modo off no interviene")
  void modoOffNoInterviene() {
    SimpleMeterRegistry registry = registryCon(FiltroCardinalidadMetricas.Modo.OFF);

    Counter.builder("plataforma.archivos.descargados").tag("uuid", "abc").register(registry);

    assertThat(registry.get("plataforma.archivos.descargados").counter().getId().getTags())
        .extracting(io.micrometer.core.instrument.Tag::getKey)
        .containsExactly("uuid");
  }

  @Test
  @DisplayName("Usa la lista de fragmentos del consumer cuando la declara")
  void respetaLaListaDelConsumer() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    registry
        .config()
        .meterFilter(
            new FiltroCardinalidadMetricas(
                FiltroCardinalidadMetricas.Modo.SANITIZAR, List.of("folio")));

    Counter.builder("plataforma.proceso.ejecutado")
        .tag("folio", "88231")
        .tag("rut", "12345678-9")
        .register(registry);

    assertThat(registry.get("plataforma.proceso.ejecutado").counter().getId().getTags())
        .extracting(io.micrometer.core.instrument.Tag::getKey)
        .containsExactly("rut");
  }

  @Test
  @DisplayName("Interpreta el modo con tolerancia: valores desconocidos o vacíos caen en sanitizar")
  void parseoDeModoTolerante() {
    assertThat(FiltroCardinalidadMetricas.Modo.desde("warn"))
        .isEqualTo(FiltroCardinalidadMetricas.Modo.WARN);
    assertThat(FiltroCardinalidadMetricas.Modo.desde("OFF"))
        .isEqualTo(FiltroCardinalidadMetricas.Modo.OFF);
    assertThat(FiltroCardinalidadMetricas.Modo.desde(null))
        .isEqualTo(FiltroCardinalidadMetricas.Modo.SANITIZAR);
    assertThat(FiltroCardinalidadMetricas.Modo.desde("cualquier-cosa"))
        .isEqualTo(FiltroCardinalidadMetricas.Modo.SANITIZAR);
  }

  private static SimpleMeterRegistry registryCon(FiltroCardinalidadMetricas.Modo modo) {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    registry.config().meterFilter(new FiltroCardinalidadMetricas(modo, List.of()));
    return registry;
  }
}
