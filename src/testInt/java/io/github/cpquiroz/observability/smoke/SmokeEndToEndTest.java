package io.github.cpquiroz.observability.smoke;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.CampoObservabilidad;
import io.github.cpquiroz.observability.aop.ObservedField;
import io.github.cpquiroz.observability.aop.ObservedProcess;
import io.github.cpquiroz.observability.mascara.PII;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/**
 * Smoke test end-to-end. Arranca un servidor real, envia requests con {@link RestClient} y
 * verifica que el pipeline entero funciona: filtro contexto, filtro validacion, aspecto,
 * respuesta con cabeceras, y JSON de error enriquecido.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    classes = SmokeEndToEndTest.AplicacionDePrueba.class)
@TestPropertySource(
    properties = {
      "spring.main.banner-mode=off",
      "logging.level.root=WARN"
    })
@DisplayName("Smoke test end-to-end del pipeline: filtros, aspecto, propagación y error attributes en HTTP real")
class SmokeEndToEndTest {

  @LocalServerPort private int port;
  @Autowired private RestClient.Builder restClientBuilder;

  private RestClient cliente() {
    return restClientBuilder.baseUrl("http://localhost:" + port).build();
  }

  @Test
  @DisplayName("Autogenera X-CORRELACION-ID con prefijo CORR- y la devuelve en el response cuando no fue enviada")
  void autogeneraCorrelacionCuandoElRequestNoLaTrae() {
    ResponseEntity<Map> response =
        cliente()
            .post()
            .uri("/procesos")
            .body(Map.of("id", "P-42", "nombre", "Juan Perez"))
            .retrieve()
            .toEntity(Map.class);

    assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
    assertThat(response.getHeaders().getFirst(CampoObservabilidad.CORRELACION_ID))
        .isNotNull()
        .startsWith("CORR-");
  }

  @Test
  @DisplayName("Refleja en el response la X-CORRELACION-ID recibida en el request")
  void conservaCorrelacionRecibidaEnElResponse() {
    String correlacion = "CORR-abcd1234-5678-4abc-9def-abcdef012345";
    HttpHeaders headers = new HttpHeaders();
    headers.set(CampoObservabilidad.CORRELACION_ID, correlacion);

    ResponseEntity<Map> response =
        cliente()
            .post()
            .uri("/procesos")
            .headers(h -> h.addAll(headers))
            .body(Map.of("id", "P-42", "nombre", "Ana"))
            .retrieve()
            .toEntity(Map.class);

    assertThat(response.getHeaders().getFirst(CampoObservabilidad.CORRELACION_ID))
        .isEqualTo(correlacion);
  }

  @Test
  @DisplayName("Incluye la X-CORRELACION-ID en el JSON de error cuando el endpoint responde 500")
  void errorAttributesIncluyeCorrelacionEnEl500() {
    HttpHeaders headers = new HttpHeaders();
    headers.set(CampoObservabilidad.CORRELACION_ID, "CORR-abcd1234-5678-4abc-9def-abcdef012345");
    HttpEntity<Map<String, Object>> entity =
        new HttpEntity<>(Map.of("id", "P-42", "nombre", "boom"), headers);

    try {
      cliente()
          .method(HttpMethod.POST)
          .uri("/procesos")
          .headers(h -> h.addAll(headers))
          .body(Map.of("id", "P-42", "nombre", "boom"))
          .retrieve()
          .toEntity(Map.class);
    } catch (org.springframework.web.client.HttpServerErrorException error) {
      assertThat(error.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
      String body = error.getResponseBodyAsString();
      assertThat(body).contains("CORR-abcd1234-5678-4abc-9def-abcdef012345");
    }
  }

  @SpringBootApplication
  @EnableAspectJAutoProxy(proxyTargetClass = true)
  static class AplicacionDePrueba {

    @Bean
    ControllerDePrueba controllerDePrueba(ServicioDePrueba servicio) {
      return new ControllerDePrueba(servicio);
    }

    @Bean
    ServicioDePrueba servicioDePrueba() {
      return new ServicioDePrueba();
    }

    @Bean
    RestClient.Builder restClientBuilder() {
      return RestClient.builder();
    }
  }

  record CrearProcesoRequest(String id, @PII String nombre) {}

  @RestController
  static class ControllerDePrueba {

    private final ServicioDePrueba servicio;

    ControllerDePrueba(ServicioDePrueba servicio) {
      this.servicio = servicio;
    }

    @PostMapping("/procesos")
    public Map<String, Object> crear(@RequestBody CrearProcesoRequest request) {
      return servicio.crear(request);
    }
  }

  @Service
  static class ServicioDePrueba {

    @ObservedProcess(
        operacion = "CREAR_PROCESO_SMOKE",
        idEvento = "PROCESO_SMOKE",
        fields = @ObservedField(name = "id", expression = "#request.id"))
    public Map<String, Object> crear(CrearProcesoRequest request) {
      if ("boom".equals(request.nombre())) {
        throw new RuntimeException("simulado");
      }
      return Map.of("id", request.id(), "creado", true);
    }
  }
}
