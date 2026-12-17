package io.github.cpquiroz.observability.cabeceras;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuracion del catalogo de cabeceras observables. Cubre las dos cabeceras core del starter
 * (correlacion, evento) con sus reglas ajustables, mas una lista abierta de cabeceras adicionales
 * que declara el consumer.
 *
 * <p>Un consumer puede modificar reglas de las core o agregar sus propias cabeceras sin tocar
 * codigo del starter. Un config server puede cambiar la lista en runtime sin redeploy.
 */
@ConfigurationProperties("plataforma.observabilidad.cabeceras")
public class PropiedadesCabeceras {

  private Correlacion correlacion = new Correlacion();
  private Evento evento = new Evento();
  private List<CabeceraAdicional> adicionales = new ArrayList<>();

  public Correlacion getCorrelacion() {
    return correlacion;
  }

  public void setCorrelacion(Correlacion correlacion) {
    this.correlacion = correlacion == null ? new Correlacion() : correlacion;
  }

  public Evento getEvento() {
    return evento;
  }

  public void setEvento(Evento evento) {
    this.evento = evento == null ? new Evento() : evento;
  }

  public List<CabeceraAdicional> getAdicionales() {
    return Collections.unmodifiableList(adicionales);
  }

  public void setAdicionales(List<CabeceraAdicional> adicionales) {
    this.adicionales = adicionales == null ? new ArrayList<>() : adicionales;
  }

  /**
   * Cabecera de correlacion X-CORRELACION-ID. Presente por default en el catalogo. Puede
   * desactivarse con {@code habilitada=false} — la cabecera queda fuera del catalogo y ningun
   * componente la lee, propaga ni autogenera.
   */
  public static class Correlacion {

    private boolean habilitada = true;
    private String nombre = "X-CORRELACION-ID";
    private boolean propagar = true;
    private boolean autogenerar = true;
    private String autogenerarPrefijo = "CORR-";
    private String patron =
        "(?i)^CORR-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$";
    private Mascara mascara = new Mascara();

    public Mascara getMascara() {
      return mascara;
    }

    public void setMascara(Mascara mascara) {
      this.mascara = mascara == null ? new Mascara() : mascara;
    }

    public boolean isHabilitada() {
      return habilitada;
    }

    public void setHabilitada(boolean habilitada) {
      this.habilitada = habilitada;
    }

    public String getNombre() {
      return nombre;
    }

    public void setNombre(String nombre) {
      this.nombre = nombre;
    }

    public boolean isPropagar() {
      return propagar;
    }

    public void setPropagar(boolean propagar) {
      this.propagar = propagar;
    }

    public boolean isAutogenerar() {
      return autogenerar;
    }

    public void setAutogenerar(boolean autogenerar) {
      this.autogenerar = autogenerar;
    }

    public String getAutogenerarPrefijo() {
      return autogenerarPrefijo;
    }

    public void setAutogenerarPrefijo(String autogenerarPrefijo) {
      this.autogenerarPrefijo = autogenerarPrefijo;
    }

    public String getPatron() {
      return patron;
    }

    public void setPatron(String patron) {
      this.patron = patron;
    }
  }

  /**
   * Cabecera X-ID-EVENTO. Presente por default en el catalogo. Puede desactivarse con
   * {@code habilitada=false} — la cabecera queda fuera del catalogo y ningun componente la lee
   * ni la propaga.
   */
  public static class Evento {

    private boolean habilitada = true;
    private String nombre = "X-ID-EVENTO";
    private boolean propagar = true;
    private String patron = "^[A-Z][A-Z0-9_]{0,127}$";
    private Mascara mascara = new Mascara();

    public Mascara getMascara() {
      return mascara;
    }

    public void setMascara(Mascara mascara) {
      this.mascara = mascara == null ? new Mascara() : mascara;
    }

    public boolean isHabilitada() {
      return habilitada;
    }

    public void setHabilitada(boolean habilitada) {
      this.habilitada = habilitada;
    }

    public String getNombre() {
      return nombre;
    }

    public void setNombre(String nombre) {
      this.nombre = nombre;
    }

    public boolean isPropagar() {
      return propagar;
    }

    public void setPropagar(boolean propagar) {
      this.propagar = propagar;
    }

    public String getPatron() {
      return patron;
    }

    public void setPatron(String patron) {
      this.patron = patron;
    }
  }

  /** Cabecera adicional declarada por el consumer. */
  public static class CabeceraAdicional {

    private String nombre;
    private boolean propagar = true;
    private String patron;
    private String autogenerarPrefijo;
    private Mascara mascara = new Mascara();

    public Mascara getMascara() {
      return mascara;
    }

    public void setMascara(Mascara mascara) {
      this.mascara = mascara == null ? new Mascara() : mascara;
    }

    public String getNombre() {
      return nombre;
    }

    public void setNombre(String nombre) {
      this.nombre = nombre;
    }

    public boolean isPropagar() {
      return propagar;
    }

    public void setPropagar(boolean propagar) {
      this.propagar = propagar;
    }

    public String getPatron() {
      return patron;
    }

    public void setPatron(String patron) {
      this.patron = patron;
    }

    public String getAutogenerarPrefijo() {
      return autogenerarPrefijo;
    }

    public void setAutogenerarPrefijo(String autogenerarPrefijo) {
      this.autogenerarPrefijo = autogenerarPrefijo;
    }
  }

  /**
   * Politica de masking configurable para el valor de una cabecera del catalogo. Ver
   * {@link MascaraCabecera} para la semantica.
   */
  public static class Mascara {

    private boolean activa = false;
    private String patron;
    private String reemplazo;

    public boolean isActiva() {
      return activa;
    }

    public void setActiva(boolean activa) {
      this.activa = activa;
    }

    public String getPatron() {
      return patron;
    }

    public void setPatron(String patron) {
      this.patron = patron;
    }

    public String getReemplazo() {
      return reemplazo;
    }

    public void setReemplazo(String reemplazo) {
      this.reemplazo = reemplazo;
    }
  }
}
