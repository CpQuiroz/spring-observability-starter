package io.github.cpquiroz.ejemplo.visor;

import io.github.cpquiroz.ejemplo.visor.modelo.LogRecibido;
import io.github.cpquiroz.ejemplo.visor.modelo.MetricaRecibida;
import io.github.cpquiroz.ejemplo.visor.modelo.SpanRecibido;
import com.google.protobuf.ByteString;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceResponse;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceResponse;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.common.v1.AnyValue;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.logs.v1.LogRecord;
import io.opentelemetry.proto.logs.v1.ResourceLogs;
import io.opentelemetry.proto.metrics.v1.Metric;
import io.opentelemetry.proto.metrics.v1.NumberDataPoint;
import io.opentelemetry.proto.metrics.v1.ResourceMetrics;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Los tres endpoints que espera cualquier exportador OTLP/HTTP. Es lo mismo que expone un
 * OpenTelemetry Collector real: mismas rutas, mismo protobuf.
 *
 * <p>Dos detalles del protocolo que se ven aqui y no en la documentacion:
 *
 * <ul>
 *   <li>El cuerpo puede venir comprimido — el starter configura {@code compression=gzip} para
 *       trazas y logs. Un receptor OTLP tiene que mirar {@code Content-Encoding}.
 *   <li>La respuesta correcta no es un 200 vacio sino el mensaje de respuesta del protocolo
 *       serializado; si no, algunos exportadores lo tratan como error de transporte.
 * </ul>
 */
@RestController
public class ReceptorOtlp {

  private static final String PROTOBUF = "application/x-protobuf";

  private final AlmacenSenales almacen;
  private final DifusorEventos difusor;

  public ReceptorOtlp(AlmacenSenales almacen, DifusorEventos difusor) {
    this.almacen = almacen;
    this.difusor = difusor;
  }

  @PostMapping(value = "/v1/traces", consumes = PROTOBUF)
  public ResponseEntity<byte[]> traces(
      @RequestBody byte[] cuerpo,
      @RequestHeader(value = "Content-Encoding", required = false) String encoding)
      throws IOException {
    ExportTraceServiceRequest peticion =
        ExportTraceServiceRequest.parseFrom(descomprimirSiHaceFalta(cuerpo, encoding));

    for (ResourceSpans recurso : peticion.getResourceSpansList()) {
      String servicio = atributo(recurso.getResource().getAttributesList(), "service.name");
      recurso.getScopeSpansList().stream()
          .flatMap(scope -> scope.getSpansList().stream())
          .map(span -> convertir(span, servicio))
          .forEach(almacen::agregarSpan);
    }
    difusor.notificarCambio();
    return respuesta(ExportTraceServiceResponse.getDefaultInstance().toByteArray());
  }

  @PostMapping(value = "/v1/logs", consumes = PROTOBUF)
  public ResponseEntity<byte[]> logs(
      @RequestBody byte[] cuerpo,
      @RequestHeader(value = "Content-Encoding", required = false) String encoding)
      throws IOException {
    ExportLogsServiceRequest peticion =
        ExportLogsServiceRequest.parseFrom(descomprimirSiHaceFalta(cuerpo, encoding));

    for (ResourceLogs recurso : peticion.getResourceLogsList()) {
      String servicio = atributo(recurso.getResource().getAttributesList(), "service.name");
      recurso.getScopeLogsList().stream()
          .flatMap(scope -> scope.getLogRecordsList().stream())
          .map(registro -> convertir(registro, servicio))
          .forEach(almacen::agregarLog);
    }
    difusor.notificarCambio();
    return respuesta(ExportLogsServiceResponse.getDefaultInstance().toByteArray());
  }

  @PostMapping(value = "/v1/metrics", consumes = PROTOBUF)
  public ResponseEntity<byte[]> metrics(
      @RequestBody byte[] cuerpo,
      @RequestHeader(value = "Content-Encoding", required = false) String encoding)
      throws IOException {
    ExportMetricsServiceRequest peticion =
        ExportMetricsServiceRequest.parseFrom(descomprimirSiHaceFalta(cuerpo, encoding));

    for (ResourceMetrics recurso : peticion.getResourceMetricsList()) {
      String servicio = atributo(recurso.getResource().getAttributesList(), "service.name");
      recurso.getScopeMetricsList().stream()
          .flatMap(scope -> scope.getMetricsList().stream())
          .forEach(metrica -> convertir(metrica, servicio).forEach(almacen::agregarMetrica));
    }
    difusor.notificarCambio();
    return respuesta(ExportMetricsServiceResponse.getDefaultInstance().toByteArray());
  }

  // -------------------------------------------------------------------------------------
  // Conversion del protobuf al modelo del visor
  // -------------------------------------------------------------------------------------

  private static SpanRecibido convertir(Span span, String servicio) {
    return new SpanRecibido(
        hex(span.getTraceId()),
        hex(span.getSpanId()),
        hex(span.getParentSpanId()),
        span.getName(),
        servicio,
        span.getStartTimeUnixNano(),
        span.getEndTimeUnixNano(),
        span.getStatus().getCode() == Status.StatusCode.STATUS_CODE_ERROR,
        atributos(span.getAttributesList()));
  }

  private static LogRecibido convertir(LogRecord registro, String servicio) {
    return new LogRecibido(
        hex(registro.getTraceId()),
        hex(registro.getSpanId()),
        servicio,
        registro.getSeverityText().isBlank() ? "INFO" : registro.getSeverityText(),
        texto(registro.getBody()),
        registro.getTimeUnixNano(),
        atributos(registro.getAttributesList()));
  }

  /**
   * Una metrica OTLP puede traer varios data points, uno por combinacion de atributos: cada
   * uno es una serie temporal distinta. Aqui se ve en concreto por que un tag con muchos
   * valores multiplica el costo.
   */
  private static List<MetricaRecibida> convertir(Metric metrica, String servicio) {
    if (metrica.hasSum()) {
      return metrica.getSum().getDataPointsList().stream()
          .map(punto -> punto(metrica.getName(), "contador", servicio, punto))
          .toList();
    }
    if (metrica.hasGauge()) {
      return metrica.getGauge().getDataPointsList().stream()
          .map(punto -> punto(metrica.getName(), "gauge", servicio, punto))
          .toList();
    }
    if (metrica.hasHistogram()) {
      return metrica.getHistogram().getDataPointsList().stream()
          .map(
              punto ->
                  new MetricaRecibida(
                      metrica.getName(),
                      "histograma",
                      servicio,
                      punto.getCount(),
                      atributos(punto.getAttributesList())))
          .toList();
    }
    return List.of();
  }

  private static MetricaRecibida punto(
      String nombre, String tipo, String servicio, NumberDataPoint punto) {
    double valor = punto.hasAsDouble() ? punto.getAsDouble() : punto.getAsInt();
    return new MetricaRecibida(nombre, tipo, servicio, valor, atributos(punto.getAttributesList()));
  }

  private static Map<String, String> atributos(List<KeyValue> pares) {
    Map<String, String> mapa = new LinkedHashMap<>();
    for (KeyValue par : pares) {
      mapa.put(par.getKey(), texto(par.getValue()));
    }
    return mapa;
  }

  private static String atributo(List<KeyValue> pares, String clave) {
    return pares.stream()
        .filter(par -> clave.equals(par.getKey()))
        .map(par -> texto(par.getValue()))
        .findFirst()
        .orElse("desconocido");
  }

  private static String texto(AnyValue valor) {
    if (valor.hasStringValue()) return valor.getStringValue();
    if (valor.hasIntValue()) return String.valueOf(valor.getIntValue());
    if (valor.hasDoubleValue()) return String.valueOf(valor.getDoubleValue());
    if (valor.hasBoolValue()) return String.valueOf(valor.getBoolValue());
    return valor.toString().trim();
  }

  private static String hex(ByteString bytes) {
    if (bytes == null || bytes.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder(bytes.size() * 2);
    for (byte b : bytes.toByteArray()) {
      sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
    }
    return sb.toString();
  }

  private static byte[] descomprimirSiHaceFalta(byte[] cuerpo, String encoding) throws IOException {
    if (encoding == null || !encoding.toLowerCase().contains("gzip")) {
      return cuerpo;
    }
    try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(cuerpo))) {
      return gzip.readAllBytes();
    }
  }

  private static ResponseEntity<byte[]> respuesta(byte[] cuerpo) {
    return ResponseEntity.ok().contentType(MediaType.valueOf(PROTOBUF)).body(cuerpo);
  }
}
