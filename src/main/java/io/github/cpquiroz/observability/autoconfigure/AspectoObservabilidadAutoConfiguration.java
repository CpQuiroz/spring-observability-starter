package io.github.cpquiroz.observability.autoconfigure;

import io.github.cpquiroz.observability.aop.AspectoProcesoObservado;
import io.github.cpquiroz.observability.aop.HandlerLogsProcesoObservado;
import io.github.cpquiroz.observability.aop.ObservedProcess;
import io.github.cpquiroz.observability.mascara.BundleMascara;
import io.github.cpquiroz.observability.mascara.MotorMascara;
import io.github.cpquiroz.observability.aop.PoliticaCamposObservabilidad;
import io.github.cpquiroz.observability.aop.PoliticaCamposObservabilidadPredeterminada;
import io.github.cpquiroz.observability.aop.ValidadorProcesosObservados;
import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.config.PropiedadesAspectoObservabilidad;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ansi.AnsiColor;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.boot.ansi.AnsiStyle;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** Activa el aspecto de procesos cuando Spring AOP esta disponible. */
@AutoConfiguration(after = CabecerasAutoConfiguration.class)
@ConditionalOnClass({Aspect.class, ObservedProcess.class})
@ConditionalOnProperty(
    prefix = "plataforma.observabilidad.aspecto",
    name = "habilitado",
    havingValue = "true",
    matchIfMissing = true)
@EnableConfigurationProperties(PropiedadesAspectoObservabilidad.class)
public class AspectoObservabilidadAutoConfiguration {

  private static final Logger LOG =
      LoggerFactory.getLogger(AspectoObservabilidadAutoConfiguration.class);

  @Bean
  @ConditionalOnMissingBean
  MotorMascara motorMascara(PropiedadesAspectoObservabilidad propiedades) {
    PropiedadesAspectoObservabilidad.Mascara mascaraConfig = propiedades.getMascara();
    List<Pattern> patterns = new ArrayList<>();
    agregarBundlesActivos(patterns, mascaraConfig.getBundles());
    for (int i = 0; i < mascaraConfig.getPatronesAdicionales().size(); i++) {
      String regex = mascaraConfig.getPatronesAdicionales().get(i);
      MotorMascara.compilarYAgregar(
          patterns,
          regex,
          "plataforma.observabilidad.aspecto.mascara.patrones-adicionales[" + i + "]");
    }
    MotorMascara motor = new MotorMascara(patterns, mascaraConfig.getReemplazo());
    if (motor.vacio() && mascaraConfig.isWarnAusente()) {
      avisarMascaraAusente();
    }
    return motor;
  }

  @Bean
  @ConditionalOnMissingBean
  AspectoProcesoObservado aspectoProcesoObservado(
      PoliticaCamposObservabilidad politica,
      CatalogoCabeceras catalogo,
      MotorMascara motorMascara,
      PropiedadesAspectoObservabilidad propiedades,
      ObjectProvider<ObservationRegistry> registryProvider) {
    ObservationRegistry registry = registryProvider.getIfAvailable(() -> resolverNoop());
    return new AspectoProcesoObservado(
        registry, politica, catalogo, motorMascara, propiedades.isLogStartHabilitado());
  }

  @Bean
  @ConditionalOnMissingBean(PoliticaCamposObservabilidad.class)
  PoliticaCamposObservabilidad politicaCamposObservabilidad() {
    return new PoliticaCamposObservabilidadPredeterminada();
  }

  /**
   * Detecta en el arranque {@code @ObservedProcess} sobre metodos que Spring AOP no
   * intercepta (privados, static, final) y avisa o falla segun
   * {@code plataforma.observabilidad.aspecto.validar-interceptables}. Es {@code static} porque los
   * {@code BeanPostProcessor} deben registrarse antes que el resto de los beans; lee la
   * property del {@code Environment} directo para no forzar la creacion temprana del bean de
   * properties.
   */
  @Bean
  static ValidadorProcesosObservados validadorProcesosObservados(
      org.springframework.core.env.Environment environment) {
    return new ValidadorProcesosObservados(
        ValidadorProcesosObservados.Modo.desde(
            environment.getProperty("plataforma.observabilidad.aspecto.validar-interceptables")));
  }

  /**
   * Handler que emite los logs {@code observed-process-*} para cada
   * {@link io.github.cpquiroz.observability.aop.ContextoProcesoObservado} disparado por el aspecto. Boot lo
   * registra automaticamente en el {@link io.micrometer.observation.ObservationRegistry} via
   * {@code ObservationRegistryPostProcessor}.
   */
  @Bean
  @ConditionalOnMissingBean
  HandlerLogsProcesoObservado handlerLogsProcesoObservado() {
    return new HandlerLogsProcesoObservado();
  }

  private static void agregarBundlesActivos(
      List<Pattern> patterns, PropiedadesAspectoObservabilidad.Bundles bundles) {
    if (bundles.isRutChileno()) {
      patterns.add(BundleMascara.RUT_CHILENO.patron());
    }
    if (bundles.isTelefonoChileno()) {
      patterns.add(BundleMascara.TELEFONO_CHILENO.patron());
    }
    if (bundles.isEmail()) {
      patterns.add(BundleMascara.EMAIL.patron());
    }
    if (bundles.isTarjetaCredito()) {
      patterns.add(BundleMascara.TARJETA_CREDITO.patron());
    }
  }

  private static ObservationRegistry resolverNoop() {
    LOG.warn(
        AnsiOutput.toString(
            AnsiColor.YELLOW,
            AnsiStyle.BOLD,
            "[plataforma-observability] ",
            AnsiStyle.NORMAL,
            "No hay ObservationRegistry en el contexto. El aspecto @ObservedProcess emite logs"
                + " pero NO produce metricas ni spans OpenTelemetry.",
            AnsiStyle.FAINT,
            " Agrega spring-boot-starter-actuator (o expone un ObservationRegistry propio) para"
                + " habilitar la instrumentacion completa.",
            AnsiStyle.NORMAL));
    return ObservationRegistry.NOOP;
  }

  private static void avisarMascaraAusente() {
    LOG.warn(
        AnsiOutput.toString(
            AnsiColor.YELLOW,
            AnsiStyle.BOLD,
            "[plataforma-observability] ",
            AnsiStyle.NORMAL,
            "Detectado uso de @ObservedProcess sin masking configurado."
                + " Cualquier informacion personal que resuelvan los @ObservedField pasa cruda al"
                + " log. Activa plataforma.observabilidad.aspecto.mascara.bundles.* o anota tus DTOs con"
                + " @PII. [plataforma-observability] Detected @ObservedProcess usage without masking"
                + " configured. Any personal information resolved by @ObservedField will be logged"
                + " in cleartext. Enable plataforma.observabilidad.aspecto.mascara.bundles.* or annotate"
                + " your DTOs with @PII."));
  }
}
