package io.github.cpquiroz.observability.aop;

import io.github.cpquiroz.observability.cabeceras.CatalogoCabeceras;
import io.github.cpquiroz.observability.cabeceras.DefinicionCabecera;
import io.github.cpquiroz.observability.mascara.MotorMascara;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.expression.EvaluationException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.ast.VariableReference;
import org.springframework.expression.spel.standard.SpelExpression;
import org.springframework.expression.spel.standard.SpelExpressionParser;

/**
 * Resuelve los campos declarados en {@link ObservedProcess} y {@link ObservedField}, aplicando la
 * politica de nombres/valores y validando obligatorios. Devuelve el resultado separado en dos
 * conjuntos: atributos de contexto (van al MDC) y atributos de evento (van a los logs y a la
 * observation). Los campos cuya expresion usa {@code #result} se resuelven despues de ejecutar
 * el metodo, via {@link #resolverResultado}.
 *
 * <p><b>Cache del plan.</b> Todo lo derivable de {@code (Method, anotacion)} — parseo SpEL,
 * validacion de nombres, choque con el catalogo, deteccion de {@code @PII}, deteccion de
 * {@code #result} — se calcula una sola vez por metodo y se cachea. Por invocacion solo se
 * evaluan las expresiones y se validan los valores.
 *
 * <p>Consulta el {@link CatalogoCabeceras} para saber cuales cabeceras son core y bajo que nombre
 * viven. Si el consumer renombro X-CORRELACION-ID a X-REQUEST-ID via
 * {@code plataforma.observabilidad.cabeceras.correlacion.nombre}, el resolver escribe en la key nueva.
 */
final class ResolvedorAtributos {

  static final String CAMPO_OPERACION = "operation";
  private static final int LARGO_MAXIMO_VALOR = 256;
  private static final Pattern NOMBRE_CAMPO = Pattern.compile("[A-Za-z][A-Za-z0-9._-]{0,127}");
  private static final Pattern ID_EVENTO_FALLBACK = Pattern.compile("[A-Z][A-Z0-9_]{0,127}");
  private static final String VARIABLE_RESULT = "result";

  private final ExpressionParser parser = new SpelExpressionParser();
  private final DefaultParameterNameDiscoverer nombres = new DefaultParameterNameDiscoverer();
  private final PoliticaCamposObservabilidad politicaCampos;
  private final CatalogoCabeceras catalogo;
  private final MotorMascara motorMascara;
  private final ConcurrentHashMap<Method, PlanProceso> planes = new ConcurrentHashMap<>();

  ResolvedorAtributos(
      PoliticaCamposObservabilidad politicaCampos,
      CatalogoCabeceras catalogo,
      MotorMascara motorMascara) {
    this.politicaCampos = politicaCampos;
    this.catalogo = catalogo;
    this.motorMascara = motorMascara;
  }

  AtributosResueltos resolver(ObservedProcess proceso, Method metodo, Object[] argumentos) {
    PlanProceso plan = planes.computeIfAbsent(metodo, m -> construirPlan(proceso, m));
    Map<String, String> contexto = new LinkedHashMap<>();
    Map<String, String> evento = new LinkedHashMap<>();

    // El aspecto solo LEE la correlacion del MDC. La autogeneracion vive en los puntos de
    // entrada (filtro HTTP, propagador de mensajeria): si aqui no hay valor, el campo no
    // aparece — senal visible de que ningun adaptador abrio contexto.
    catalogo
        .correlacion()
        .ifPresent(
            def -> agregarSiValido(contexto, def.nombre(), MDC.get(def.nombre()), false, metodo));

    Optional<DefinicionCabecera> defEvento = catalogo.evento();
    if (defEvento.isPresent()) {
      agregarSiValido(
          contexto,
          defEvento.get().nombre(),
          valorActualO(defEvento.get().nombre(), plan.eventoLocal()),
          true,
          metodo);
    }

    Map<String, String> metricas = new LinkedHashMap<>();
    MethodBasedEvaluationContext contextoSpel =
        new MethodBasedEvaluationContext(null, metodo, argumentos, nombres);
    for (CampoPlan campo : plan.camposEntrada()) {
      String valor = evaluar(campo, contextoSpel, metodo, true);
      String finalValor = aplicarMascara(politicaCampos.normalizarValor(campo.nombre(), valor), campo);
      // Los scopes son aditivos sobre el log: CONTEXT agrega el MDC, METRIC agrega el tag de
      // la metrica y del span, y ambos aparecen igual como keyValuePair del evento.
      if (campo.scope() == ObservedFieldScope.CONTEXT) {
        agregarSiValido(contexto, campo.nombre(), finalValor, campo.required(), metodo);
      } else if (campo.scope() == ObservedFieldScope.METRIC) {
        agregarSiValido(metricas, campo.nombre(), finalValor, campo.required(), metodo);
      }
      agregarSiValido(evento, campo.nombre(), finalValor, campo.required(), metodo);
    }
    return new AtributosResueltos(
        Map.copyOf(contexto), Map.copyOf(evento), Map.copyOf(metricas), plan);
  }

  /**
   * Resuelve los campos con {@code #result} despues de ejecutar el metodo. Una expresion que
   * falla al evaluar (por ejemplo un path sobre un resultado null) omite el campo — salvo que
   * sea {@code required}, en cuyo caso lanza {@link IllegalStateException}: el contrato de la
   * anotacion promete ese campo en el evento de fin.
   */
  AtributosResultado resolverResultado(
      PlanProceso plan, Method metodo, Object[] argumentos, Object resultado) {
    if (plan.camposResultado().isEmpty()) {
      return AtributosResultado.vacio();
    }
    MethodBasedEvaluationContext contextoSpel =
        new MethodBasedEvaluationContext(null, metodo, argumentos, nombres);
    contextoSpel.setVariable(VARIABLE_RESULT, resultado);
    Map<String, String> evento = new LinkedHashMap<>();
    Map<String, String> metricas = new LinkedHashMap<>();
    for (CampoPlan campo : plan.camposResultado()) {
      String valor = evaluar(campo, contextoSpel, metodo, false);
      String finalValor = aplicarMascara(politicaCampos.normalizarValor(campo.nombre(), valor), campo);
      if (campo.scope() == ObservedFieldScope.METRIC) {
        agregarSiValido(metricas, campo.nombre(), finalValor, campo.required(), metodo);
      }
      agregarSiValido(evento, campo.nombre(), finalValor, campo.required(), metodo);
    }
    return new AtributosResultado(Map.copyOf(evento), Map.copyOf(metricas));
  }

  private String evaluar(
      CampoPlan campo, MethodBasedEvaluationContext contextoSpel, Method metodo, boolean entrada) {
    try {
      Object resultado = campo.expresion().getValue(contextoSpel);
      return resultado == null ? null : String.valueOf(resultado);
    } catch (EvaluationException error) {
      if (entrada || campo.required()) {
        throw new IllegalStateException(
            "No fue posible evaluar " + campo.nombre() + " en " + metodo.getName(), error);
      }
      return null;
    }
  }

  private PlanProceso construirPlan(ObservedProcess proceso, Method metodo) {
    validarProceso(proceso, metodo);
    String eventoLocal = proceso.idEvento().isBlank() ? proceso.operacion() : proceso.idEvento();
    List<CampoPlan> entrada = new ArrayList<>();
    List<CampoPlan> resultado = new ArrayList<>();
    for (ObservedField field : proceso.fields()) {
      String nombre = validarNombre(field.name(), metodo);
      politicaCampos.validarNombre(nombre);
      if (catalogo.contiene(nombre)) {
        throw new IllegalStateException(
            "El campo "
                + nombre
                + " pertenece al catalogo de cabeceras. Se administra desde el filtro HTTP o"
                + " desde @ObservedProcess (correlacion/idEvento), no desde @ObservedField.");
      }
      Expression expresion = parser.parseExpression(field.expression());
      boolean usaResult = usaVariableResult(expresion);
      if (usaResult && field.scope() == ObservedFieldScope.CONTEXT) {
        // El MDC se abre antes de ejecutar; un valor del resultado llegaria tarde.
        throw new IllegalStateException(
            "El campo "
                + nombre
                + " en "
                + metodo.getName()
                + " usa #result con scope=CONTEXT: el MDC se abre antes de ejecutar el metodo."
                + " Usa scope=EVENT.");
      }
      // La deteccion de @PII por reflexion aplica a paths sobre argumentos; para #result el
      // consumer usa mask=true explicito.
      boolean piiPorAnotacion =
          !usaResult && DetectorPii.marcada(expresion, nombresParametros(metodo), metodo);
      CampoPlan campo =
          new CampoPlan(
              nombre, expresion, field.required(), field.mask() || piiPorAnotacion, field.scope());
      if (usaResult) {
        resultado.add(campo);
      } else {
        entrada.add(campo);
      }
    }
    return new PlanProceso(
        proceso.operacion(), eventoLocal, List.copyOf(entrada), List.copyOf(resultado));
  }

  private static boolean usaVariableResult(Expression expresion) {
    if (!(expresion instanceof SpelExpression spel)) {
      return false;
    }
    return contieneVariableResult(spel.getAST());
  }

  private static boolean contieneVariableResult(SpelNode nodo) {
    if (nodo instanceof VariableReference varRef
        && ("#" + VARIABLE_RESULT).equals(varRef.toStringAST())) {
      return true;
    }
    for (int i = 0; i < nodo.getChildCount(); i++) {
      if (contieneVariableResult(nodo.getChild(i))) {
        return true;
      }
    }
    return false;
  }

  private String aplicarMascara(String valor, CampoPlan campo) {
    if (valor == null || valor.isBlank()) {
      return valor;
    }
    if (campo.mascarar()) {
      return motorMascara.reemplazo();
    }
    return motorMascara.enmascarar(valor);
  }

  private String[] nombresParametros(Method metodo) {
    String[] resueltos = nombres.getParameterNames(metodo);
    if (resueltos != null) return resueltos;
    return new String[metodo.getParameterCount()];
  }

  private static void agregarSiValido(
      Map<String, String> atributos,
      String nombre,
      String valor,
      boolean obligatorio,
      Method metodo) {
    boolean valido =
        valor != null
            && !valor.isBlank()
            && valor.length() <= LARGO_MAXIMO_VALOR
            && valor.indexOf('\r') < 0
            && valor.indexOf('\n') < 0;
    if (obligatorio && !valido) {
      throw new IllegalStateException(
          "No fue posible resolver " + nombre + " en " + metodo.getName());
    }
    if (valido) {
      atributos.put(nombre, valor.trim());
    }
  }

  private static String valorActualO(String claveMdc, String respaldo) {
    String actual = MDC.get(claveMdc);
    return actual == null || actual.isBlank() ? respaldo : actual;
  }

  private static String validarNombre(String nombre, Method metodo) {
    String normalizado = nombre == null ? "" : nombre.trim();
    if (!NOMBRE_CAMPO.matcher(normalizado).matches()) {
      throw new IllegalStateException(
          "Nombre de campo invalido en @ObservedProcess de " + metodo.getName());
    }
    return normalizado;
  }

  private void validarProceso(ObservedProcess proceso, Method metodo) {
    if (proceso == null || proceso.operacion().isBlank()) {
      throw new IllegalStateException(
          "@ObservedProcess.operacion no puede estar vacio en " + metodo.getName());
    }
    String evento = proceso.idEvento().isBlank() ? proceso.operacion() : proceso.idEvento();
    Pattern patronEvento =
        catalogo
            .evento()
            .map(DefinicionCabecera::patron)
            .orElse(ID_EVENTO_FALLBACK);
    if (patronEvento != null && !patronEvento.matcher(evento).matches()) {
      throw new IllegalStateException(
          "@ObservedProcess.idEvento no cumple el patron del catalogo para "
              + catalogo.evento().map(DefinicionCabecera::nombre).orElse("evento")
              + " en "
              + metodo.getName());
    }
  }

  record CampoPlan(
      String nombre,
      Expression expresion,
      boolean required,
      boolean mascarar,
      ObservedFieldScope scope) {}

  record PlanProceso(
      String operacion,
      String eventoLocal,
      List<CampoPlan> camposEntrada,
      List<CampoPlan> camposResultado) {}

  record AtributosResueltos(
      Map<String, String> contexto,
      Map<String, String> evento,
      Map<String, String> metricas,
      PlanProceso plan) {}

  /** Atributos resueltos sobre el valor de retorno, separados por destino. */
  record AtributosResultado(Map<String, String> evento, Map<String, String> metricas) {

    static AtributosResultado vacio() {
      return new AtributosResultado(Map.of(), Map.of());
    }
  }
}
