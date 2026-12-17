package io.github.cpquiroz.observability.metricas;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Guardrail de cardinalidad: intercepta las metricas al registrarse y quita los tags cuyo
 * nombre delata un identificador.
 *
 * <p>Cada combinacion distinta de tags crea una serie temporal en el backend. Un tag con el
 * numero de operacion, el RUT o el nombre del archivo genera series ilimitadas: encarece la
 * factura, satura la memoria del proceso y termina con el backend rechazando escrituras. Es un
 * error facil de cometer y caro de descubrir, porque la aplicacion sigue funcionando.
 *
 * <p>Este filtro no adivina por el valor — no puede, porque solo ve el primer registro. Actua
 * por el <b>nombre del tag</b>, que es donde el error se declara: {@code correlacionId},
 * {@code rut}, {@code nombreArchivo}, {@code uuid}. La comparacion normaliza mayusculas y
 * separadores, asi que {@code X-CORRELACION-ID}, {@code correlacion_id} y
 * {@code correlacionId} se detectan igual.
 *
 * <p>Tres modos ({@code plataforma.observabilidad.metricas.cardinalidad.modo}):
 *
 * <ul>
 *   <li>{@code sanitizar} (default): quita el tag y deja pasar la metrica. La serie sobrevive
 *       sin la dimension venenosa y se emite un WARN por metrica afectada.
 *   <li>{@code warn}: no toca nada, solo advierte. Util para diagnosticar antes de activar la
 *       sanitizacion en un servicio ya desplegado.
 *   <li>{@code off}: desactiva el guardrail.
 * </ul>
 *
 * <p>Los identificadores que este filtro rechaza no se pierden: su lugar son los logs y los
 * spans, que estan disenados para llevarlos.
 */
public final class FiltroCardinalidadMetricas implements MeterFilter {

  /** Modo de reaccion ante un tag de alta cardinalidad. */
  public enum Modo {
    OFF,
    WARN,
    SANITIZAR;

    public static Modo desde(String valor) {
      if (valor == null || valor.isBlank()) {
        return SANITIZAR;
      }
      try {
        return Modo.valueOf(valor.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException invalido) {
        return SANITIZAR;
      }
    }
  }

  /**
   * Fragmentos de nombre que delatan un identificador. Se comparan contra el nombre del tag
   * normalizado (minusculas, sin guiones, puntos ni underscores).
   */
  public static final List<String> FRAGMENTOS_PROHIBIDOS_DEFAULT =
      List.of(
          "correlacion",
          "correlation",
          "traceid",
          "spanid",
          "requestid",
          "sessionid",
          "userid",
          "uuid",
          "idoperacion",
          "operationid",
          "nombrearchivo",
          "filename",
          "rut",
          "email",
          "telefono",
          "tarjeta",
          "timestamp");

  private static final Logger LOG = LoggerFactory.getLogger(FiltroCardinalidadMetricas.class);

  private final Modo modo;
  private final List<String> fragmentosProhibidos;
  private final Set<String> advertidos = ConcurrentHashMap.newKeySet();

  public FiltroCardinalidadMetricas(Modo modo, List<String> fragmentosProhibidos) {
    this.modo = modo;
    this.fragmentosProhibidos =
        fragmentosProhibidos == null || fragmentosProhibidos.isEmpty()
            ? FRAGMENTOS_PROHIBIDOS_DEFAULT
            : List.copyOf(fragmentosProhibidos);
  }

  @Override
  public Meter.Id map(Meter.Id id) {
    if (modo == Modo.OFF) {
      return id;
    }
    List<Tag> conservados = new ArrayList<>();
    List<String> sospechosos = new ArrayList<>();
    for (Tag tag : id.getTags()) {
      if (esSospechoso(tag.getKey())) {
        sospechosos.add(tag.getKey());
        if (modo == Modo.WARN) {
          conservados.add(tag);
        }
      } else {
        conservados.add(tag);
      }
    }
    if (sospechosos.isEmpty()) {
      return id;
    }
    advertirUnaVez(id, sospechosos);
    return modo == Modo.WARN ? id : id.replaceTags(conservados);
  }

  private boolean esSospechoso(String clave) {
    String normalizada = normalizar(clave);
    for (String fragmento : fragmentosProhibidos) {
      if (normalizada.contains(fragmento)) {
        return true;
      }
    }
    return false;
  }

  private static String normalizar(String clave) {
    StringBuilder limpio = new StringBuilder(clave.length());
    for (int i = 0; i < clave.length(); i++) {
      char c = clave.charAt(i);
      if (c != '-' && c != '_' && c != '.') {
        limpio.append(Character.toLowerCase(c));
      }
    }
    return limpio.toString();
  }

  /**
   * Una advertencia por metrica y conjunto de tags: el filtro corre en cada registro de meter
   * y un WARN por invocacion inundaria el log del arranque.
   */
  private void advertirUnaVez(Meter.Id id, List<String> sospechosos) {
    if (!advertidos.add(id.getName() + sospechosos)) {
      return;
    }
    if (modo == Modo.SANITIZAR) {
      LOG.warn(
          "[plataforma-observability] La metrica {} declara tags de alta cardinalidad {} y fueron"
              + " removidos: cada valor distinto crea una serie temporal nueva. Los"
              + " identificadores van a los logs y a los spans, no a las metricas. Para"
              + " diagnosticar sin remover, usa"
              + " plataforma.observabilidad.metricas.cardinalidad.modo=warn.",
          id.getName(),
          sospechosos);
    } else {
      LOG.warn(
          "[plataforma-observability] La metrica {} declara tags de alta cardinalidad {}. El modo"
              + " actual solo advierte: los tags siguen activos y cada valor distinto crea una"
              + " serie temporal nueva.",
          id.getName(),
          sospechosos);
    }
  }
}
