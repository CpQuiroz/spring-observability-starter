package io.github.cpquiroz.observability.cabeceras;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("CatalogoCabeceras publica el catálogo core y las cabeceras adicionales del consumer")
class CatalogoCabecerasTest {

  @Test
  @DisplayName("Publica X-CORRELACION-ID y X-ID-EVENTO como propagables con defaults de la plataforma")
  void publicaCoreConDefaultsPlataforma() {
    CatalogoCabeceras catalogo = new CatalogoCabeceras(new PropiedadesCabeceras());

    assertThat(catalogo.todas())
        .extracting(DefinicionCabecera::nombre)
        .containsExactly("X-CORRELACION-ID", "X-ID-EVENTO");
    assertThat(catalogo.propagables()).hasSize(2);
    assertThat(catalogo.conAutogeneracion())
        .extracting(DefinicionCabecera::nombre)
        .containsExactly("X-CORRELACION-ID");
  }

  @Test
  @DisplayName("Autogenera correlación con prefijo CORR- seguido de un UUID v4 de 36 caracteres")
  void autogeneraCorrelacionConPrefijoPlataforma() {
    CatalogoCabeceras catalogo = new CatalogoCabeceras(new PropiedadesCabeceras());

    String generado = catalogo.autogenerar("X-CORRELACION-ID");

    assertThat(generado).startsWith("CORR-").hasSize("CORR-".length() + 36);
  }

  @Test
  @DisplayName("No publica cabeceras core cuando el consumer las desactiva en las properties")
  void permiteDesactivarCabecerasCore() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    props.getCorrelacion().setHabilitada(false);
    props.getEvento().setHabilitada(false);

    CatalogoCabeceras catalogo = new CatalogoCabeceras(props);

    assertThat(catalogo.todas()).isEmpty();
  }

  @Test
  @DisplayName("Mantiene la cabecera core que sigue habilitada cuando la otra se desactiva")
  void desactivarSoloUnaCoreDejaLaOtra() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    props.getEvento().setHabilitada(false);

    CatalogoCabeceras catalogo = new CatalogoCabeceras(props);

    assertThat(catalogo.todas())
        .extracting(DefinicionCabecera::nombre)
        .containsExactly("X-CORRELACION-ID");
  }

  @Test
  @DisplayName("Agrega cabeceras adicionales del consumer al final del catálogo respetando el orden declarado")
  void agregaCabecerasAdicionalesEnOrdenDeclarado() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    PropiedadesCabeceras.CabeceraAdicional tenant = new PropiedadesCabeceras.CabeceraAdicional();
    tenant.setNombre("X-TENANT-ID");
    tenant.setPatron("^[a-z]{2,8}$");
    PropiedadesCabeceras.CabeceraAdicional canal = new PropiedadesCabeceras.CabeceraAdicional();
    canal.setNombre("X-CANAL");
    canal.setAutogenerarPrefijo("CANAL-");
    props.setAdicionales(List.of(tenant, canal));

    CatalogoCabeceras catalogo = new CatalogoCabeceras(props);

    assertThat(catalogo.todas())
        .extracting(DefinicionCabecera::nombre)
        .containsExactly("X-CORRELACION-ID", "X-ID-EVENTO", "X-TENANT-ID", "X-CANAL");
    assertThat(catalogo.autogenerar("X-CANAL")).startsWith("CANAL-");
  }

  @Test
  @DisplayName("Valida el valor contra el patrón regex y rechaza null, blanco o inyecciones CRLF")
  void validaValorContraPatron() {
    CatalogoCabeceras catalogo = new CatalogoCabeceras(new PropiedadesCabeceras());
    DefinicionCabecera correlacion = catalogo.definicion("X-CORRELACION-ID").orElseThrow();

    assertThat(correlacion.esValido("CORR-550e8400-e29b-41d4-a716-446655440000")).isTrue();
    assertThat(correlacion.esValido("no-cumple-formato")).isFalse();
    assertThat(correlacion.esValido("valor\r\ncon-crlf")).isFalse();
    assertThat(correlacion.esValido("")).isFalse();
    assertThat(correlacion.esValido(null)).isFalse();
  }

  @Test
  @DisplayName("Encuentra cabeceras ignorando mayúsculas y minúsculas como exige RFC 9110")
  void buscaCabecerasCaseInsensitive() {
    CatalogoCabeceras catalogo = new CatalogoCabeceras(new PropiedadesCabeceras());

    assertThat(catalogo.contiene("x-correlacion-id")).isTrue();
    assertThat(catalogo.contiene("X-Correlacion-Id")).isTrue();
    assertThat(catalogo.definicion("x-id-evento")).isPresent();
    assertThat(catalogo.autogenerar("x-correlacion-id")).startsWith("CORR-");
  }

  @Test
  @DisplayName("Lanza IllegalArgumentException si una cabecera adicional no tiene nombre")
  void rechazaCabeceraAdicionalSinNombre() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    props.setAdicionales(List.of(new PropiedadesCabeceras.CabeceraAdicional()));

    assertThatThrownBy(() -> new CatalogoCabeceras(props))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("sin nombre");
  }

  @Test
  @DisplayName("Lanza IllegalArgumentException cuando hay dos cabeceras adicionales con el mismo nombre")
  void rechazaAdicionalesDuplicadasEntreSi() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    PropiedadesCabeceras.CabeceraAdicional una = new PropiedadesCabeceras.CabeceraAdicional();
    una.setNombre("X-TENANT-ID");
    PropiedadesCabeceras.CabeceraAdicional otra = new PropiedadesCabeceras.CabeceraAdicional();
    otra.setNombre("X-TENANT-ID");
    props.setAdicionales(List.of(una, otra));

    assertThatThrownBy(() -> new CatalogoCabeceras(props))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("duplicada");
  }

  @Test
  @DisplayName("Lanza IllegalArgumentException cuando una adicional pisa una core aunque cambie la capitalización")
  void rechazaAdicionalQuePisaUnaCore() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    PropiedadesCabeceras.CabeceraAdicional impostora = new PropiedadesCabeceras.CabeceraAdicional();
    impostora.setNombre("x-correlacion-id");
    props.setAdicionales(List.of(impostora));

    assertThatThrownBy(() -> new CatalogoCabeceras(props))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("duplicada");
  }

  @Test
  @DisplayName("Aplica la máscara declarada por cabecera adicional al escribir en el MDC")
  void aplicaMascaraConfiguradaEnCabeceraAdicional() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    PropiedadesCabeceras.CabeceraAdicional rut = new PropiedadesCabeceras.CabeceraAdicional();
    rut.setNombre("X-RUT");
    rut.setPropagar(false);
    PropiedadesCabeceras.Mascara mascaraRut = new PropiedadesCabeceras.Mascara();
    mascaraRut.setActiva(true);
    rut.setMascara(mascaraRut);

    PropiedadesCabeceras.CabeceraAdicional tarjeta = new PropiedadesCabeceras.CabeceraAdicional();
    tarjeta.setNombre("X-TARJETA");
    tarjeta.setPropagar(false);
    PropiedadesCabeceras.Mascara mascaraTarjeta = new PropiedadesCabeceras.Mascara();
    mascaraTarjeta.setActiva(true);
    mascaraTarjeta.setPatron("^(\\d{4}).*(\\d{4})$");
    mascaraTarjeta.setReemplazo("$1****$2");
    tarjeta.setMascara(mascaraTarjeta);
    props.setAdicionales(List.of(rut, tarjeta));

    CatalogoCabeceras catalogo = new CatalogoCabeceras(props);

    DefinicionCabecera rutDef = catalogo.definicion("X-RUT").orElseThrow();
    DefinicionCabecera tarjetaDef = catalogo.definicion("X-TARJETA").orElseThrow();

    assertThat(rutDef.enmascararParaMdc("12345678")).isEqualTo("*****");
    assertThat(tarjetaDef.enmascararParaMdc("4111111111111111")).isEqualTo("4111****1111");
  }

  @Test
  @DisplayName("Lanza IllegalArgumentException cuando una cabecera con máscara activa es propagable")
  void rechazaMascaraActivaEnCabeceraPropagable() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    PropiedadesCabeceras.CabeceraAdicional rut = new PropiedadesCabeceras.CabeceraAdicional();
    rut.setNombre("X-RUT");
    rut.setPropagar(true);
    PropiedadesCabeceras.Mascara mascara = new PropiedadesCabeceras.Mascara();
    mascara.setActiva(true);
    rut.setMascara(mascara);
    props.setAdicionales(List.of(rut));

    assertThatThrownBy(() -> new CatalogoCabeceras(props))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("incompatible con propagar=true");
  }

  @Test
  @DisplayName("Lanza IllegalArgumentException en el arranque cuando el reemplazo de la máscara tiene backreferences inválidas")
  void rechazaReemplazoConBackreferenceInvalida() {
    PropiedadesCabeceras props = new PropiedadesCabeceras();
    PropiedadesCabeceras.CabeceraAdicional rut = new PropiedadesCabeceras.CabeceraAdicional();
    rut.setNombre("X-RUT");
    rut.setPropagar(false);
    PropiedadesCabeceras.Mascara mascara = new PropiedadesCabeceras.Mascara();
    mascara.setActiva(true);
    mascara.setPatron("^(\\d{4}).*$");
    mascara.setReemplazo("$1****$9");
    rut.setMascara(mascara);
    props.setAdicionales(List.of(rut));

    assertThatThrownBy(() -> new CatalogoCabeceras(props))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Reemplazo de mascara invalido");
  }
}
