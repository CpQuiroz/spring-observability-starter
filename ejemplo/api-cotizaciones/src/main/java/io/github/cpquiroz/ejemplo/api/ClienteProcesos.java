package io.github.cpquiroz.ejemplo.api;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Cliente hacia {@code srv-procesos}. No declara ninguna cabecera de correlacion: el
 * {@code RequestInterceptor} que registra el starter agrega las cabeceras propagables del
 * catalogo a cada llamada, y Micrometer agrega el {@code traceparent} W3C que hace que el
 * span del servicio destino cuelgue del span de este.
 */
@FeignClient(name = "srv-procesos", url = "${ejemplo.srv-procesos.url:http://localhost:8081}")
public interface ClienteProcesos {

  @PostMapping("/procesos")
  RegistroProcesoRespuesta registrar(@RequestBody RegistroProcesoRequest request);
}
