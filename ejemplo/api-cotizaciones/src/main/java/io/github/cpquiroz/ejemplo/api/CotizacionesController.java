package io.github.cpquiroz.ejemplo.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Entrada HTTP. No tiene ni una linea de codigo de observabilidad: el filtro del starter ya
 * abrio el contexto (con la correlacion recibida o una nueva) antes de que este metodo
 * corra, asi que cualquier log de aqui hacia abajo sale correlacionado.
 */
@RestController
@RequestMapping("/cotizaciones")
public class CotizacionesController {

  private static final Logger log = LoggerFactory.getLogger(CotizacionesController.class);

  private final RecibirCotizacion recibirCotizacion;

  public CotizacionesController(RecibirCotizacion recibirCotizacion) {
    this.recibirCotizacion = recibirCotizacion;
  }

  @PostMapping
  public ResponseEntity<CotizacionAceptada> recibir(@RequestBody CotizacionRequest request) {
    log.info("Cotizacion recibida por el borde HTTP para la institucion {}", request.institucion());
    return ResponseEntity.ok(recibirCotizacion.ejecutar(request));
  }
}
