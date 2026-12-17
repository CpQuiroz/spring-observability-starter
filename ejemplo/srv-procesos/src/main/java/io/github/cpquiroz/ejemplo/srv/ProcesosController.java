package io.github.cpquiroz.ejemplo.srv;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/procesos")
public class ProcesosController {

  private final RegistrarProceso registrarProceso;

  public ProcesosController(RegistrarProceso registrarProceso) {
    this.registrarProceso = registrarProceso;
  }

  @PostMapping
  public ResponseEntity<ProcesoRegistrado> registrar(@RequestBody RegistroRequest request) {
    return ResponseEntity.ok(registrarProceso.ejecutar(request));
  }
}
