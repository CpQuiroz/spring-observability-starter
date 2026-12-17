package io.github.cpquiroz.ejemplo.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * Borde HTTP del ejemplo: recibe la solicitud de cotizacion y delega el registro del proceso
 * en {@code srv-procesos}.
 *
 * <p>Lo unico que este servicio hace por la observabilidad es agregar la dependencia al
 * starter y anotar su caso de uso. El resto — correlacion, propagacion a Feign, spans,
 * metricas, masking — llega solo.
 */
@SpringBootApplication
@EnableFeignClients
public class ApiCotizacionesApplication {

  public static void main(String[] args) {
    SpringApplication.run(ApiCotizacionesApplication.class, args);
  }
}
