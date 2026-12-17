package io.github.cpquiroz.ejemplo.visor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Collector de juguete con vista web.
 *
 * <p>Expone los tres endpoints OTLP que esperan los exportadores ({@code /v1/traces},
 * {@code /v1/metrics}, {@code /v1/logs}), parsea el protobuf igual que lo haria un
 * OpenTelemetry Collector real, y publica lo recibido en una pagina que se actualiza en vivo
 * por Server-Sent Events.
 *
 * <p>No pretende reemplazar a Grafana ni a Cloud Trace: existe para que se vea, en una sola
 * pantalla y sin instalar nada, como se conectan las tres senales que produce una sola
 * llamada entre dos servicios.
 */
@SpringBootApplication
public class VisorApplication {

  public static void main(String[] args) {
    SpringApplication.run(VisorApplication.class, args);
  }
}
