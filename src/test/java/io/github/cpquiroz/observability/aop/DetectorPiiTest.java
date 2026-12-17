package io.github.cpquiroz.observability.aop;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.cpquiroz.observability.mascara.PII;
import java.lang.reflect.Method;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;

@DisplayName("DetectorPii identifica expresiones SpEL que resuelven a targets anotados con @PII")
class DetectorPiiTest {

  private final SpelExpressionParser parser = new SpelExpressionParser();

  @Test
  @DisplayName("Marca la expresión cuando apunta a un record component anotado con @PII")
  void detectaPiiEnRecordComponent() {
    Expression expr = parser.parseExpression("#req.nombre");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"req"}, metodo("conRecord", ClienteRecord.class));

    assertThat(marcada).isTrue();
  }

  @Test
  @DisplayName("No marca la expresión cuando la property de destino no está anotada con @PII")
  void noMarcaCuandoElPropertyNoTieneAnotacion() {
    Expression expr = parser.parseExpression("#req.id");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"req"}, metodo("conRecord", ClienteRecord.class));

    assertThat(marcada).isFalse();
  }

  @Test
  @DisplayName("Marca la expresión cuando apunta a un field @PII de una clase tradicional")
  void detectaPiiEnFieldDeClaseTradicional() {
    Expression expr = parser.parseExpression("#req.email");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"req"}, metodo("conPojo", ClientePojo.class));

    assertThat(marcada).isTrue();
  }

  @Test
  @DisplayName("Marca la expresión cuando @PII está sobre el getter y no sobre el field")
  void detectaPiiViaGetter() {
    Expression expr = parser.parseExpression("#req.telefono");

    boolean marcada =
        DetectorPii.marcada(
            expr, new String[] {"req"}, metodo("conGetter", ClienteConGetter.class));

    assertThat(marcada).isTrue();
  }

  @Test
  @DisplayName("Recorre paths anidados y marca cuando el último componente es @PII")
  void detectaPiiEnPathAnidado() {
    Expression expr = parser.parseExpression("#req.datos.direccion");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"req"}, metodo("conSolicitud", SolicitudPago.class));

    assertThat(marcada).isTrue();
  }

  @Test
  @DisplayName("Marca la expresión #param cuando el parámetro del método está anotado con @PII")
  void detectaPiiEnParametroDirecto() {
    Expression expr = parser.parseExpression("#rut");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"rut"}, metodo("conParametroPii", String.class));

    assertThat(marcada).isTrue();
  }

  @Test
  @DisplayName("No marca la expresión #param cuando el parámetro no está anotado")
  void noMarcaParametroSinAnotacion() {
    Expression expr = parser.parseExpression("#folio");

    boolean marcada =
        DetectorPii.marcada(
            expr, new String[] {"folio"}, metodo("conParametroSinPii", String.class));

    assertThat(marcada).isFalse();
  }

  @Test
  @DisplayName("No marca expresiones con selectores tipo #items.?[activo].nombre")
  void noMarcaExpresionesComplejasConSeleccion() {
    Expression expr = parser.parseExpression("#items.?[activo].nombre");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"items"}, metodo("conLista", java.util.List.class));

    assertThat(marcada).isFalse();
  }

  @Test
  @DisplayName("No marca expresiones que terminan en llamada a método como toUpperCase()")
  void noMarcaExpresionesConLlamadaAMetodo() {
    Expression expr = parser.parseExpression("#req.nombre.toUpperCase()");

    boolean marcada =
        DetectorPii.marcada(expr, new String[] {"req"}, metodo("conRecord", ClienteRecord.class));

    assertThat(marcada).isFalse();
  }

  @Test
  @DisplayName("Aplica duck typing y reconoce @PII definida en otro package")
  void duckTypingRespetaAnotacionEnOtroPackage() {
    Expression expr = parser.parseExpression("#req.dato");

    boolean marcada =
        DetectorPii.marcada(
            expr, new String[] {"req"}, metodo("conCustom", ConAnotacionCustom.class));

    assertThat(marcada).isTrue();
  }

  @Test
  @DisplayName("No marca cuando la anotación se llama distinto a PII, aunque sea semánticamente equivalente")
  void noMarcaCuandoLaAnotacionTieneOtroNombre() {
    Expression expr = parser.parseExpression("#req.dato");

    boolean marcada =
        DetectorPii.marcada(
            expr, new String[] {"req"}, metodo("conSensitive", ConAnotacionSensitive.class));

    assertThat(marcada).isFalse();
  }

  private static Method metodo(String nombre, Class<?>... tipos) {
    try {
      return Metodos.class.getDeclaredMethod(nombre, tipos);
    } catch (NoSuchMethodException error) {
      throw new AssertionError(error);
    }
  }

  /** Métodos carrier: proveen tipos y anotaciones de parámetros reales al detector. */
  @SuppressWarnings("unused")
  static class Metodos {
    void conRecord(ClienteRecord req) {}

    void conPojo(ClientePojo req) {}

    void conGetter(ClienteConGetter req) {}

    void conSolicitud(SolicitudPago req) {}

    void conLista(java.util.List<Object> items) {}

    void conCustom(ConAnotacionCustom req) {}

    void conSensitive(ConAnotacionSensitive req) {}

    void conParametroPii(@PII String rut) {}

    void conParametroSinPii(String folio) {}
  }

  record ClienteRecord(String id, @PII String nombre) {}

  static class ClientePojo {
    @PII public String email;
    public String id;
  }

  static class ClienteConGetter {
    private String telefono;

    @PII
    public String getTelefono() {
      return telefono;
    }
  }

  record Datos(@PII String direccion, String otro) {}

  record SolicitudPago(String monto, Datos datos) {}

  static class ConAnotacionCustom {
    @com.otro.vendor.PII public String dato;
  }

  static class ConAnotacionSensitive {
    @Sensitive public String dato;
  }

  @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
  @java.lang.annotation.Target({
      java.lang.annotation.ElementType.FIELD,
      java.lang.annotation.ElementType.METHOD
  })
  public @interface Sensitive {}
}
