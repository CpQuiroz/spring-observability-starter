[← Documentación](../README.md)

# Error attributes enriquecidos

Este documento describe cómo el starter enriquece las respuestas de error de Spring Boot con `traceId`, `spanId` y las cabeceras propagables del catálogo.

## Qué hace

`ObservabilidadErrorAttributesCustomizer` extiende `DefaultErrorAttributes` de Spring Boot. Se registra con `@ConditionalOnMissingBean(ErrorAttributes.class)` y antes de `ErrorMvcAutoConfiguration`: Boot detecta el bean del starter y no registra el suyo, y un consumer que declara su propio `ErrorAttributes` gana sin conflicto.

Responsabilidad: agregar metadata de observabilidad al mapa de `ErrorAttributes` que Spring Boot construye para cualquier respuesta de error (404, 500, ProblemDetail devuelto por un `@ExceptionHandler`).

**No** decide el shape de la respuesta. **No** mapea excepciones a status codes. **No** loguea. Solo enriquece el mapa que el `BasicErrorController` o el `ErrorAttributes` consumer va a serializar.

## Por qué sirve

Un cliente que recibe un `500 Internal Server Error` sin metadata queda a ciegas. No tiene forma de reportar el problema al equipo dueño del servicio salvo pegando el timestamp aproximado.

Con este customizer, el body del error incluye:

- `traceId` y `spanId`: para pegar en Grafana Tempo, Cloud Trace o similar y ver el span completo.
- Cabeceras propagables del catálogo (`X-CORRELACION-ID`, `X-ID-EVENTO`, adicionales del consumer con `propagar=true`): para buscar en el log aggregator.

El cliente pega cualquiera de esos valores al ticket y el equipo llega directo al problema.

## Body enriquecido vs default

**Body por defecto de Spring Boot:**

```json
{
  "timestamp": "2026-08-13T10:00:00.123+00:00",
  "status": 500,
  "error": "Internal Server Error",
  "message": "algo salio mal",
  "path": "/procesos/42"
}
```

**Body con el customizer del starter:**

```json
{
  "timestamp": "2026-08-13T10:00:00.123+00:00",
  "status": 500,
  "error": "Internal Server Error",
  "message": "algo salio mal",
  "path": "/procesos/42",
  "traceId": "0af7651916cd43dd8448eb211c80319c",
  "spanId": "b7ad6b7169203331",
  "X-CORRELACION-ID": "CORR-550e8400-e29b-41d4-a716-446655440000",
  "X-ID-EVENTO": "PROCESO_CREADO"
}
```

Un cliente puede buscar `X-CORRELACION-ID=CORR-550e...` en el log aggregator y encontrar todos los logs del server que corresponden a la falla.

## Cómo se activa

Con el starter en el classpath, el customizer se registra por `ObservabilidadWebAutoConfiguration`. No requiere configuración adicional.

Opt-out: `plataforma.observabilidad.http.error-attributes-habilitado: false`.

## Compatibilidad con `@ControllerAdvice` propio

El customizer no reemplaza controllers ni advices. Un consumer con `@ControllerAdvice` que devuelve un shape custom (`{ "errorCode": "...", "errorMessage": "..." }`) sigue devolviendo su estructura. Si ese advice usa el `ErrorAttributes` del contexto (por ejemplo, para completar el mensaje o el path), recibe el mapa enriquecido y puede copiar los campos que interesen.

Si el advice construye la respuesta desde cero sin pasar por `ErrorAttributes`, este customizer no aparece en el body. En ese caso, el advice debe agregar los campos a mano:

```java
@ExceptionHandler(Exception.class)
public ResponseEntity<ErrorResponse> handle(Exception ex) {
  String traceId = MDC.get("traceId");
  String correlacion = MDC.get("X-CORRELACION-ID");
  return ResponseEntity.status(500)
      .body(new ErrorResponse("ERR_INTERNAL", ex.getMessage(), traceId, correlacion));
}
```

## Origen de las cabeceras

El customizer prefiere el request attribute que deposita `FiltroContextoObservabilidadHttp` durante el pipeline del filter:

```java
request.setAttribute(FiltroContextoObservabilidadHttp.ATRIBUTO_REQUEST_CABECERAS, Map.copyOf(atributos));
```

**Motivo.** El MDC ya se cerró para cuando Spring Boot construye la respuesta de error. El try-with-resources del filtro restauró el MDC previo antes de que el error handler se ejecute. El request attribute sobrevive al cierre del MDC.

Como fallback, si el request attribute no existe (por ejemplo, un error emitido antes o fuera del filter chain), el customizer lee del MDC actual. Sirve para errores en filtros anteriores o en el propio arranque.

## Sobrescribir con un bean propio

Un consumer que necesita un `ErrorAttributes` custom simplemente declara el suyo:

```java
@Configuration
public class ConfiguracionErroresCustom {

  @Bean
  public ErrorAttributes miErrorAttributes(CatalogoCabeceras catalogo) {
    return new ErrorAttributesCustom(catalogo);
  }
}
```

Gracias a `@ConditionalOnMissingBean(ErrorAttributes.class)`, el bean del consumer gana y el del starter no se registra — sin `@Primary` ni conflictos. Para conservar el enriquecimiento con `traceId` y cabeceras, extender `ObservabilidadErrorAttributesCustomizer` en vez de reimplementar desde cero:

```java
public class ErrorAttributesCustom extends ObservabilidadErrorAttributesCustomizer {

  public ErrorAttributesCustom(CatalogoCabeceras catalogo) {
    super(catalogo);
  }

  @Override
  public Map<String, Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
    Map<String, Object> atributos = super.getErrorAttributes(request, options);
    atributos.put("aplicacion", "srv-notificaciones");
    return atributos;
  }
}
```

## Casos borde

### El body no incluye `traceId` ni cabeceras

Verificar:

1. `plataforma.observabilidad.http.error-attributes-habilitado` no está en `false`.
2. El request pasó por `FiltroContextoObservabilidadHttp` (la ruta no está en `rutas-excluidas`).
3. Micrometer Tracing está activo (`spring-boot-starter-actuator` en classpath) para que `traceId` y `spanId` estén en el MDC.

### Un consumer declara su propio `ErrorAttributes`

El bean del starter no se registra (`@ConditionalOnMissingBean`). El body de error pierde `traceId` y cabeceras salvo que el bean propio los agregue — extender `ObservabilidadErrorAttributesCustomizer` para conservarlos.

### La respuesta llega sin body

Ocurre con 204 No Content o cuando el response ya se comprometió antes de que el error handler actúe. El customizer no puede intervenir en esos casos — no hay body para enriquecer.

### El error se emite fuera del filter chain

Errores tempranos (fallo del `DispatcherServlet`, error de parsing HTTP) pueden no pasar por `FiltroContextoObservabilidadHttp`. El request attribute no existe. El customizer cae al fallback del MDC, que puede o no tener valores según cuánto avanzó la request.

### Cabeceras adicionales con `propagar: false`

No aparecen en el body de error. El customizer solo incluye cabeceras propagables.

## Enlaces

- [Cabeceras HTTP y catálogo](cabeceras-http.md)
- [Correlación y trace context](correlacion-y-trace.md)
- [Propagación de salida](propagacion-salida.md)
