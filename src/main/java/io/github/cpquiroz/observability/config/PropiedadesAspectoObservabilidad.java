package io.github.cpquiroz.observability.config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuracion del aspecto de procesos observados. Namespace
 * {@code plataforma.observabilidad.aspecto.*}.
 *
 * <p>Cada {@code @ObservedProcess} puede sobrescribir localmente {@code logStart} en su propia
 * declaracion.
 */
@ConfigurationProperties("plataforma.observabilidad.aspecto")
public class PropiedadesAspectoObservabilidad {

  private boolean logStartHabilitado = true;
  private Mascara mascara = new Mascara();

  /** Cuando {@code true}, el aspecto emite {@code observed-process-start} para cada metodo. */
  public boolean isLogStartHabilitado() {
    return logStartHabilitado;
  }

  public void setLogStartHabilitado(boolean logStartHabilitado) {
    this.logStartHabilitado = logStartHabilitado;
  }

  public Mascara getMascara() {
    return mascara;
  }

  public void setMascara(Mascara mascara) {
    this.mascara = mascara == null ? new Mascara() : mascara;
  }

  /**
   * Configuracion del sistema de masking de PII sobre valores resueltos por
   * {@code @ObservedField}.
   *
   * <p>Bundles como boolean individual para autocompletado en IntelliJ. Patrones-adicionales
   * complementan los bundles con regex propios del consumer. Reemplazo default: {@code *****}.
   */
  public static class Mascara {

    private Bundles bundles = new Bundles();
    private List<String> patronesAdicionales = new ArrayList<>();
    private String reemplazo = "*****";
    private boolean warnAusente = true;

    public Bundles getBundles() {
      return bundles;
    }

    public void setBundles(Bundles bundles) {
      this.bundles = bundles == null ? new Bundles() : bundles;
    }

    public List<String> getPatronesAdicionales() {
      return Collections.unmodifiableList(patronesAdicionales);
    }

    public void setPatronesAdicionales(List<String> patronesAdicionales) {
      this.patronesAdicionales =
          patronesAdicionales == null ? new ArrayList<>() : new ArrayList<>(patronesAdicionales);
    }

    public String getReemplazo() {
      return reemplazo;
    }

    public void setReemplazo(String reemplazo) {
      this.reemplazo = reemplazo == null || reemplazo.isEmpty() ? "*****" : reemplazo;
    }

    /**
     * Cuando {@code true} (default), el starter emite un WARN al arrancar si no hay ningun
     * bundle activado ni patrones-adicionales. Se apaga con {@code false} para consumers que
     * conscientemente no aplican masking (batch interno sin PII, por ejemplo).
     */
    public boolean isWarnAusente() {
      return warnAusente;
    }

    public void setWarnAusente(boolean warnAusente) {
      this.warnAusente = warnAusente;
    }
  }

  /**
   * Bundles hardcoded de PII con formato deterministico. Cada boolean activa un pattern del
   * catalogo del starter.
   */
  public static class Bundles {

    private boolean rutChileno = false;
    private boolean telefonoChileno = false;
    private boolean email = false;
    private boolean tarjetaCredito = false;

    public boolean isRutChileno() {
      return rutChileno;
    }

    public void setRutChileno(boolean rutChileno) {
      this.rutChileno = rutChileno;
    }

    public boolean isTelefonoChileno() {
      return telefonoChileno;
    }

    public void setTelefonoChileno(boolean telefonoChileno) {
      this.telefonoChileno = telefonoChileno;
    }

    public boolean isEmail() {
      return email;
    }

    public void setEmail(boolean email) {
      this.email = email;
    }

    public boolean isTarjetaCredito() {
      return tarjetaCredito;
    }

    public void setTarjetaCredito(boolean tarjetaCredito) {
      this.tarjetaCredito = tarjetaCredito;
    }
  }
}
