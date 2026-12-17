package io.github.cpquiroz.ejemplo.srv;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Servicio interno del ejemplo: registra el proceso de negocio que le encarga
 * {@code api-cotizaciones}.
 *
 * <p>Recibe la correlacion en las cabeceras HTTP y el {@code traceparent} W3C, asi que sus
 * spans cuelgan del span del borde y sus logs comparten el mismo identificador. Nada de eso
 * requiere codigo aqui.
 */
@SpringBootApplication
public class SrvProcesosApplication {

  public static void main(String[] args) {
    SpringApplication.run(SrvProcesosApplication.class, args);
  }
}
