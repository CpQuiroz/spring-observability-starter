package io.github.cpquiroz.ejemplo.visor;

import io.github.cpquiroz.ejemplo.visor.modelo.LogRecibido;
import io.github.cpquiroz.ejemplo.visor.modelo.MetricaRecibida;
import io.github.cpquiroz.ejemplo.visor.modelo.SpanRecibido;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/**
 * Memoria del visor. Guarda las ultimas senales recibidas agrupadas por traza, que es como
 * se leen: una traza es "una transaccion" y sus spans, logs y metricas son las tres vistas
 * de esa misma transaccion.
 *
 * <p>Es deliberadamente simple — un mapa acotado en memoria, sin persistencia. Un Collector
 * real hace esto mismo a otra escala y lo reenvia a un backend.
 */
@Component
public class AlmacenSenales {

  /** Cuantas trazas conserva antes de descartar las mas viejas. */
  private static final int MAX_TRAZAS = 12;

  private final Map<String, List<SpanRecibido>> spansPorTraza = new ConcurrentHashMap<>();
  private final Map<String, List<LogRecibido>> logsPorTraza = new ConcurrentHashMap<>();
  private final List<String> ordenLlegada = new CopyOnWriteArrayList<>();
  private final Map<String, MetricaRecibida> metricas = new ConcurrentHashMap<>();
  private final List<LogRecibido> logsSinTraza = new CopyOnWriteArrayList<>();

  public void agregarSpan(SpanRecibido span) {
    if (esRuidoDeInfraestructura(span)) {
      return;
    }
    registrarTraza(span.traceId());
    spansPorTraza.computeIfAbsent(span.traceId(), t -> new CopyOnWriteArrayList<>()).add(span);
  }

  /**
   * Los sondeos de Kubernetes y las llamadas a Actuator generan trazas legitimas pero sin
   * valor didactico: taparian la traza de negocio en la pantalla. Un backend real las
   * conserva y se filtran en la consulta; aqui se descartan al entrar.
   */
  private static boolean esRuidoDeInfraestructura(SpanRecibido span) {
    String nombre = span.nombre() == null ? "" : span.nombre().toLowerCase();
    return nombre.contains("/actuator") || nombre.contains("/eventos") || nombre.contains("/estado");
  }

  public void agregarLog(LogRecibido log) {
    if (log.traceId() == null || log.traceId().isBlank()) {
      // Log emitido fuera de una operacion observada (arranque, tarea de fondo).
      logsSinTraza.add(log);
      if (logsSinTraza.size() > 50) {
        logsSinTraza.remove(0);
      }
      return;
    }
    registrarTraza(log.traceId());
    logsPorTraza.computeIfAbsent(log.traceId(), t -> new CopyOnWriteArrayList<>()).add(log);
  }

  public void agregarMetrica(MetricaRecibida metrica) {
    // Cada combinacion nombre+tags es una serie: se sobreescribe el ultimo valor observado.
    metricas.put(metrica.clave(), metrica);
  }

  /** Trazas de la mas reciente a la mas antigua, con sus spans y logs ya ordenados. */
  public List<Traza> trazas() {
    List<Traza> resultado = new ArrayList<>();
    List<String> ids = new ArrayList<>(ordenLlegada);
    for (int i = ids.size() - 1; i >= 0; i--) {
      String traceId = ids.get(i);
      List<SpanRecibido> spans = new ArrayList<>(spansPorTraza.getOrDefault(traceId, List.of()));
      List<LogRecibido> logs = new ArrayList<>(logsPorTraza.getOrDefault(traceId, List.of()));
      if (spans.isEmpty() && logs.isEmpty()) {
        continue;
      }
      spans.sort(Comparator.comparingLong(SpanRecibido::inicioNanos));
      logs.sort(Comparator.comparingLong(LogRecibido::timestampNanos));
      resultado.add(new Traza(traceId, spans, logs));
    }
    return resultado;
  }

  public List<MetricaRecibida> metricas() {
    List<MetricaRecibida> lista = new ArrayList<>(metricas.values());
    lista.sort(Comparator.comparing(MetricaRecibida::nombre).thenComparing(MetricaRecibida::clave));
    return lista;
  }

  public List<LogRecibido> logsSinTraza() {
    return List.copyOf(logsSinTraza);
  }

  public void limpiar() {
    spansPorTraza.clear();
    logsPorTraza.clear();
    metricas.clear();
    logsSinTraza.clear();
    ordenLlegada.clear();
  }

  private void registrarTraza(String traceId) {
    if (!ordenLlegada.contains(traceId)) {
      ordenLlegada.add(traceId);
      while (ordenLlegada.size() > MAX_TRAZAS) {
        String viejo = ordenLlegada.remove(0);
        spansPorTraza.remove(viejo);
        logsPorTraza.remove(viejo);
      }
    }
  }

  /**
   * Una transaccion completa: sus spans (el arbol de llamadas) y sus logs (lo que paso
   * dentro). Comparten el {@code traceId}, y por eso se pueden mostrar juntos.
   */
  public record Traza(String traceId, List<SpanRecibido> spans, List<LogRecibido> logs) {

    public long inicioNanos() {
      return spans.stream().mapToLong(SpanRecibido::inicioNanos).min().orElse(0L);
    }

    public long duracionTotalMs() {
      long inicio = inicioNanos();
      long fin = spans.stream().mapToLong(SpanRecibido::finNanos).max().orElse(inicio);
      return Math.max(1, (fin - inicio) / 1_000_000);
    }

    /** Servicios distintos que participaron: lo que hace visible el salto entre aplicaciones. */
    public List<String> servicios() {
      Map<String, Boolean> vistos = new LinkedHashMap<>();
      spans.forEach(s -> vistos.put(s.servicio(), true));
      return List.copyOf(vistos.keySet());
    }

    public String correlacion() {
      return logs.stream()
          .map(LogRecibido::correlacion)
          .filter(c -> !c.isBlank())
          .findFirst()
          .orElse("");
    }

    public boolean conError() {
      return spans.stream().anyMatch(SpanRecibido::conError);
    }
  }
}
