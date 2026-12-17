package io.github.cpquiroz.observability.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuracion de las metricas del starter. Namespace {@code plataforma.observabilidad.metricas.*}.
 *
 * <p>Cubre el tag global {@code service.name} que se agrega a todas las metricas producidas
 * por el proceso y el guardrail de cardinalidad que protege el backend de tags que son
 * identificadores.
 */
@ConfigurationProperties("plataforma.observabilidad.metricas")
public class PropiedadesObservabilidadMetricas {

  private boolean tagServiceNameHabilitado = true;
  private Cardinalidad cardinalidad = new Cardinalidad();

  public boolean isTagServiceNameHabilitado() {
    return tagServiceNameHabilitado;
  }

  public void setTagServiceNameHabilitado(boolean tagServiceNameHabilitado) {
    this.tagServiceNameHabilitado = tagServiceNameHabilitado;
  }

  public Cardinalidad getCardinalidad() {
    return cardinalidad;
  }

  public void setCardinalidad(Cardinalidad cardinalidad) {
    this.cardinalidad = cardinalidad == null ? new Cardinalidad() : cardinalidad;
  }

  /**
   * Guardrail de cardinalidad. Ver
   * {@code io.github.cpquiroz.observability.metricas.FiltroCardinalidadMetricas}.
   */
  public static class Cardinalidad {

    private String modo = "sanitizar";
    private List<String> fragmentosProhibidos = new ArrayList<>();
    private int maxMetricas = -1;

    /** {@code sanitizar} (default), {@code warn} u {@code off}. */
    public String getModo() {
      return modo;
    }

    public void setModo(String modo) {
      this.modo = modo == null || modo.isBlank() ? "sanitizar" : modo;
    }

    /**
     * Reemplaza la lista default de fragmentos de nombre que delatan un identificador. Vacia
     * (default) usa la lista del starter.
     */
    public List<String> getFragmentosProhibidos() {
      return Collections.unmodifiableList(fragmentosProhibidos);
    }

    public void setFragmentosProhibidos(List<String> fragmentosProhibidos) {
      this.fragmentosProhibidos =
          fragmentosProhibidos == null ? new ArrayList<>() : new ArrayList<>(fragmentosProhibidos);
    }

    /**
     * Tope de metricas distintas que el proceso puede registrar. Superado el tope, las nuevas
     * se descartan y se preserva la memoria del proceso. {@code -1} (default) desactiva el
     * tope.
     */
    public int getMaxMetricas() {
      return maxMetricas;
    }

    public void setMaxMetricas(int maxMetricas) {
      this.maxMetricas = maxMetricas;
    }
  }
}
