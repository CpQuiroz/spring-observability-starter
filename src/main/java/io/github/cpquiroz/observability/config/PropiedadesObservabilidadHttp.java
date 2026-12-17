package io.github.cpquiroz.observability.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuracion del filtro HTTP de contexto del starter (traslada cabeceras al MDC). Namespace
 * {@code plataforma.observabilidad.http.*}.
 */
@ConfigurationProperties("plataforma.observabilidad.http")
public class PropiedadesObservabilidadHttp {

  private boolean contextoHabilitado = true;

  /**
   * Rutas donde el filtro de contexto no corre: probes y management ({@code /actuator/**}) y
   * documentacion de API. Trafico tecnico sin valor de correlacion.
   */
  private List<String> rutasExcluidas =
      new ArrayList<>(
          List.of(
              "/actuator/**",
              "/swagger-ui/**",
              "/v3/api-docs/**"));

  public boolean isContextoHabilitado() {
    return contextoHabilitado;
  }

  public void setContextoHabilitado(boolean contextoHabilitado) {
    this.contextoHabilitado = contextoHabilitado;
  }

  public List<String> getRutasExcluidas() {
    return Collections.unmodifiableList(rutasExcluidas);
  }

  public void setRutasExcluidas(List<String> rutasExcluidas) {
    this.rutasExcluidas =
        rutasExcluidas == null ? new ArrayList<>() : new ArrayList<>(rutasExcluidas);
  }
}
