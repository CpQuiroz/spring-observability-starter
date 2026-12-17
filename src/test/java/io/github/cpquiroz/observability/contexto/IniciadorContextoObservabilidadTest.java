package io.github.cpquiroz.observability.contexto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.PropiedadesCabeceras;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

@DisplayName("IniciadorContextoObservabilidad abre contexto en procesos sin HTTP ni mensajería")
class IniciadorContextoObservabilidadTest {

  private static final String CORRELACION_VALIDA = "CORR-550e8400-e29b-41d4-a716-446655440000";

  private final IniciadorContextoObservabilidad iniciador =
      new IniciadorContextoObservabilidad(new CatalogoCabeceras(new PropiedadesCabeceras()));

  @AfterEach
  void limpiar() {
    MDC.clear();
  }

  @Test
  @DisplayName("Acuña una correlación nueva con el prefijo del catálogo cuando el proceso nace aquí")
  @SuppressWarnings("try")
  void abrirNuevoAcunaCorrelacion() {
    try (var alcance = iniciador.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID))
          .startsWith("CORR-")
          .hasSize("CORR-".length() + 36);
      assertThat(MDC.get(CampoObservabilidad.ID_EVENTO)).isEqualTo("CARGA_DIARIA_ARCHIVOS");
    }
  }

  @Test
  @DisplayName("Hereda la correlación recibida en lugar de acuñar una nueva")
  @SuppressWarnings("try")
  void continuarHeredaLaCorrelacionRecibida() {
    try (var alcance = iniciador.continuar(CORRELACION_VALIDA, "PROCESO_ARCHIVO_GCS")) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).isEqualTo(CORRELACION_VALIDA);
      assertThat(MDC.get(CampoObservabilidad.ID_EVENTO)).isEqualTo("PROCESO_ARCHIVO_GCS");
    }
  }

  @Test
  @DisplayName("Sanitiza una correlación recibida inválida y autogenera, sin rechazar el proceso")
  @SuppressWarnings("try")
  void continuarSanitizaValorInvalido() {
    try (var alcance = iniciador.continuar("no-cumple-el-patron", "PROCESO_ARCHIVO_GCS")) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID))
          .startsWith("CORR-")
          .isNotEqualTo("no-cumple-el-patron");
    }
  }

  @Test
  @DisplayName("Autogenera cuando la correlación recibida es null")
  @SuppressWarnings("try")
  void continuarConNullAutogenera() {
    try (var alcance = iniciador.continuar(null, "PROCESO_ARCHIVO_GCS")) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).startsWith("CORR-");
    }
  }

  @Test
  @DisplayName("Restaura el MDC al estado previo cuando se cierra el alcance")
  @SuppressWarnings("try")
  void restauraElMdcAlCerrar() {
    try (var alcance = iniciador.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).isNotNull();
    }

    assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).isNull();
    assertThat(MDC.get(CampoObservabilidad.ID_EVENTO)).isNull();
  }

  @Test
  @DisplayName("No pisa las claves ajenas que otro componente puso en el hilo")
  @SuppressWarnings("try")
  void noPisaClavesAjenas() {
    MDC.put("traceId", "0af7651916cd43dd8448eb211c80319c");

    try (var alcance = iniciador.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
      assertThat(MDC.get("traceId")).isEqualTo("0af7651916cd43dd8448eb211c80319c");
    }

    assertThat(MDC.get("traceId")).isEqualTo("0af7651916cd43dd8448eb211c80319c");
  }

  @Test
  @DisplayName("Lanza IllegalArgumentException cuando el idEvento no cumple el patrón del catálogo")
  void rechazaIdEventoInvalido() {
    assertThatThrownBy(() -> iniciador.abrirNuevo("carga-con-minusculas-y-guiones"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("idEvento invalido");
  }

  @Test
  @DisplayName("Abre solo la correlación cuando el proceso no declara idEvento")
  @SuppressWarnings("try")
  void permiteAbrirSinIdEvento() {
    try (var alcance = iniciador.abrirNuevo(null)) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).startsWith("CORR-");
      assertThat(MDC.get(CampoObservabilidad.ID_EVENTO)).isNull();
    }
  }

  @Test
  @DisplayName("Respeta el nombre y el prefijo que el consumer configuró en el catálogo")
  @SuppressWarnings("try")
  void respetaNombreYPrefijoConfigurados() {
    PropiedadesCabeceras propiedades = new PropiedadesCabeceras();
    propiedades.getCorrelacion().setNombre("X-REQUEST-ID");
    propiedades.getCorrelacion().setAutogenerarPrefijo("ACME-");
    propiedades.getCorrelacion().setPatron("^ACME-.+$");
    IniciadorContextoObservabilidad propio =
        new IniciadorContextoObservabilidad(new CatalogoCabeceras(propiedades));

    try (var alcance = propio.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
      assertThat(MDC.get("X-REQUEST-ID")).startsWith("ACME-");
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).isNull();
    }
    assertThat(propio.nombreCabeceraCorrelacion()).contains("X-REQUEST-ID");
  }

  @Test
  @DisplayName("No escribe correlación cuando el consumer desactivó la autogeneración y no llega valor")
  @SuppressWarnings("try")
  void sinAutogeneracionYSinValorNoEscribeCorrelacion() {
    PropiedadesCabeceras propiedades = new PropiedadesCabeceras();
    propiedades.getCorrelacion().setAutogenerar(false);
    IniciadorContextoObservabilidad propio =
        new IniciadorContextoObservabilidad(new CatalogoCabeceras(propiedades));

    try (var alcance = propio.abrirNuevo("CARGA_DIARIA_ARCHIVOS")) {
      assertThat(MDC.get(CampoObservabilidad.CORRELACION_ID)).isNull();
      assertThat(MDC.get(CampoObservabilidad.ID_EVENTO)).isEqualTo("CARGA_DIARIA_ARCHIVOS");
    }
  }
}
