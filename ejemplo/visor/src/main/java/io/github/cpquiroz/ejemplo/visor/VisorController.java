package io.github.cpquiroz.ejemplo.visor;

import io.github.cpquiroz.ejemplo.visor.modelo.SpanRecibido;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Vista del visor: la pagina, el canal SSE, el estado en JSON y el disparo de escenarios. */
@Controller
public class VisorController {

  private static final Logger log = LoggerFactory.getLogger(VisorController.class);

  private static final List<String> INSTITUCIONES = List.of("ENTIDAD-A", "ENTIDAD-B", "ENTIDAD-C");
  private static final List<String> RUTS =
      List.of("12.345.678-9", "9.876.543-K", "18.234.567-1", "7.654.321-0");

  private final AlmacenSenales almacen;
  private final DifusorEventos difusor;
  private final RestClient cliente;

  public VisorController(
      AlmacenSenales almacen,
      DifusorEventos difusor,
      RestClient.Builder builder,
      @Value("${ejemplo.api-cotizaciones.url}") String urlApi) {
    this.almacen = almacen;
    this.difusor = difusor;
    this.cliente = builder.baseUrl(urlApi).build();
  }

  @GetMapping("/")
  public String pagina(Model model) {
    model.addAttribute("escenarios", Escenario.values());
    return "visor";
  }

  /** Canal por el que el servidor avisa que llego telemetria nueva. */
  @GetMapping("/eventos")
  public SseEmitter eventos() {
    return difusor.suscribir();
  }

  /** Estado completo que la pagina renderiza. */
  @GetMapping(value = "/estado", produces = MediaType.APPLICATION_JSON_VALUE)
  @ResponseBody
  public Map<String, Object> estado() {
    return Map.of(
        "trazas", almacen.trazas().stream().map(this::comoMapa).toList(),
        "metricas", almacen.metricas(),
        "logsSinTraza", almacen.logsSinTraza());
  }

  @PostMapping("/disparar/{clave}")
  @ResponseBody
  public Map<String, String> disparar(@PathVariable String clave) {
    Escenario escenario = Escenario.desde(clave);
    // El escenario 'pii' es funcionalmente el caso feliz: lo que cambia es donde mirar.
    String escenarioServicio = escenario == Escenario.PII ? "feliz" : escenario.clave();

    Map<String, Object> cuerpo =
        Map.of(
            "folio", "COT-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(),
            "rutCliente", RUTS.get(ThreadLocalRandom.current().nextInt(RUTS.size())),
            "institucion",
                INSTITUCIONES.get(ThreadLocalRandom.current().nextInt(INSTITUCIONES.size())),
            "montoImponible", ThreadLocalRandom.current().nextLong(400_000, 2_500_000),
            "escenario", escenarioServicio);

    try {
      cliente.post().uri("/cotizaciones").body(cuerpo).retrieve().toBodilessEntity();
      return Map.of("resultado", "ok", "escenario", escenario.clave());
    } catch (RuntimeException error) {
      // El escenario de error termina aqui: la excepcion viaja como 500 desde api-cotizaciones.
      log.info("El escenario {} termino con error, que es lo esperado", escenario.clave());
      return Map.of("resultado", "error", "escenario", escenario.clave());
    }
  }

  @PostMapping("/limpiar")
  @ResponseBody
  public Map<String, String> limpiar() {
    almacen.limpiar();
    difusor.notificarCambio();
    return Map.of("resultado", "ok");
  }

  /**
   * Aplana la traza para el navegador y precalcula la geometria del waterfall: cada span sabe
   * que porcentaje del ancho ocupa y desde donde arranca.
   */
  private Map<String, Object> comoMapa(AlmacenSenales.Traza traza) {
    long inicio = traza.inicioNanos();
    long totalMs = traza.duracionTotalMs();
    List<Map<String, Object>> spans =
        traza.spans().stream().map(span -> comoMapa(span, inicio, totalMs)).toList();

    Map<String, Object> mapa = new LinkedHashMap<>();
    mapa.put("traceId", traza.traceId());
    mapa.put("correlacion", traza.correlacion());
    mapa.put("servicios", traza.servicios());
    mapa.put("duracionTotalMs", totalMs);
    mapa.put("conError", traza.conError());
    mapa.put("spans", spans);
    mapa.put("logs", traza.logs());
    return mapa;
  }

  private Map<String, Object> comoMapa(SpanRecibido span, long inicioTraza, long totalMs) {
    long offsetMs = Math.max(0, (span.inicioNanos() - inicioTraza) / 1_000_000);
    double izquierda = totalMs == 0 ? 0 : Math.min((offsetMs * 100.0) / totalMs, 98.0);
    double ancho =
        totalMs == 0 ? 100 : Math.max(1.5, (span.duracionMs() * 100.0) / totalMs);

    Map<String, Object> mapa = new LinkedHashMap<>();
    mapa.put("nombre", span.nombre());
    mapa.put("servicio", span.servicio());
    mapa.put("spanId", span.spanId());
    mapa.put("parentSpanId", span.parentSpanId());
    mapa.put("esRaiz", span.esRaiz());
    mapa.put("duracionMs", span.duracionMs());
    mapa.put("offsetMs", offsetMs);
    mapa.put("izquierda", izquierda);
    mapa.put("ancho", Math.min(ancho, 100.0 - izquierda));
    mapa.put("conError", span.conError());
    mapa.put("atributos", span.atributos());
    return mapa;
  }
}
