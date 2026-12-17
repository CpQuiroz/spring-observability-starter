# Ejemplo ejecutable de observabilidad

Dos servicios que se llaman entre sí, instrumentados con el starter, y un visor donde se ve
—en vivo— la traza, los logs y las métricas que produce esa llamada.

La observabilidad distribuida cuesta de explicar en prosa: verla funcionando una vez ahorra
media wiki. Eso es lo que hace este ejemplo.

## Arrancar

```powershell
cd ejemplo
gradle levantarEjemplo
```

Después, abrir **http://localhost:8090** y disparar los escenarios desde ahí.

Los tres servicios corren en el mismo build:

| Servicio | Puerto | Rol |
|---|---|---|
| `visor` | 8090 | Recibe OTLP de los otros dos y publica la pantalla |
| `api-cotizaciones` | 8080 | Borde HTTP: recibe la solicitud y llama a `srv-procesos` |
| `srv-procesos` | 8081 | Servicio interno: registra el proceso de negocio |

`Ctrl+C` detiene los tres. Si algún puerto queda ocupado (Gradle a veces deja el proceso Java
hijo vivo), en PowerShell:

```powershell
Get-NetTCPConnection -LocalPort 8080,8081,8090 -State Listen |
  Select-Object -ExpandProperty OwningProcess -Unique |
  ForEach-Object { Stop-Process -Id $_ -Force }
```

El ejemplo consume el starter por **composite build** (`includeBuild('..')` en su
`settings.gradle`): compila el código fuente del repo padre, así que cualquier cambio en el
starter se refleja al reiniciar, sin publicar nada.

## Qué mirar

### El waterfall de la traza

Una sola transacción, cuatro spans, dos servicios:

```
http post /cotizaciones          api-cotizaciones   213 ms   (raíz)
  └ recibir_cotizacion           api-cotizaciones   208 ms
      └ http post /procesos      srv-procesos        95 ms
          └ registrar_proceso    srv-procesos        92 ms
```

El span de `srv-procesos` cuelga del de `api-cotizaciones` porque el `traceparent` W3C viajó
en la llamada Feign. Ninguno de los dos servicios escribe una línea de código para eso.

### Los logs

Los de **ambos** servicios comparten `traceId` y `X-CORRELACION-ID`. El borde generó la
correlación (nadie la mandó en el request) y el interceptor la propagó.

### Las métricas

`plataforma.observed.process` etiquetada por `operation`, `outcome`, `institucion` y `estado`, más
los contadores de negocio (`plataforma.cotizaciones.recibidas`, `plataforma.procesos.registrados`) y el
resumen de montos. Cada combinación de tags es una serie temporal distinta — por eso
`institucion` puede ser tag y `folio` no.

## Los cinco escenarios

| Botón | Qué demuestra |
|---|---|
| **Caso feliz** | La traza completa cruzando los dos servicios, con el `traceId` compartido. |
| **Operación lenta** | `warnSobreMs = 300` en la anotación: el `observed-process-end` sale en **WARN** con `thresholdMs`, sin un `if` en el código. |
| **Con error** | `observed-process-error` con `error.type` y el origen apuntando a la línea real de `RegistrarProceso`, no a un frame de Spring. |
| **Con dato personal** | El RUT anotado con `@PII` sale como `*****` en logs, spans y métricas. El código de negocio no hace nada. |
| **Cardinalidad** | `srv-procesos` intenta usar el folio como tag de métrica; el guardrail lo remueve y avisa. |

## Cómo está instrumentado

Todo el código de observabilidad del ejemplo cabe en una anotación
(`RecibirCotizacion.java`):

```java
@ObservedProcess(
    operacion = "RECIBIR_COTIZACION",
    idEvento = "COTIZACION_RECIBIDA",
    fields = {
        @ObservedField(name = "institucion", expression = "#request.institucion",
                       scope = ObservedFieldScope.METRIC),   // valores acotados -> tag
        @ObservedField(name = "rutCliente", expression = "#request.rutCliente"),
                                                             // @PII en el DTO -> enmascarado
        @ObservedField(name = "folio", expression = "#request.folio"),
                                                             // identificador -> solo al log
        @ObservedField(name = "estadoFinal", expression = "#result.estado",
                       scope = ObservedFieldScope.METRIC)     // se resuelve tras ejecutar
    })
public CotizacionAceptada ejecutar(CotizacionRequest request) { ... }
```

Las métricas de negocio se declaran con Micrometer directo, porque el starter no envuelve esa
API — solo deja el registry configurado y exportando.

## El visor es un Collector de juguete

Expone `/v1/traces`, `/v1/metrics` y `/v1/logs`, las mismas rutas que un OpenTelemetry
Collector real, y parsea el mismo protobuf (`opentelemetry-proto`). Los servicios no saben que
del otro lado hay una página web en vez de Tempo o Cloud Trace: **exportan exactamente lo
mismo que exportarían en producción**.

La pantalla se actualiza por Server-Sent Events: cada señal que llega dispara un evento y el
navegador re-renderiza. Sin refrescar, sin polling.

Dos detalles del protocolo que este código muestra y la documentación no suele mencionar: el
cuerpo puede venir comprimido con gzip (el starter usa `compression=gzip` para trazas y logs),
y la respuesta correcta no es un 200 vacío sino el mensaje de respuesta del protocolo
serializado.

## Para qué sirve tener esto en el repo

Además de enseñar, es la única prueba que ejercita el contrato completo con **dos procesos
reales hablando entre sí**. Hay comportamientos que ningún test unitario alcanza: que el
`traceparent` sobreviva al salto HTTP, que el nombre del span sea legible en un backend, que
el appender OTLP esté realmente conectado al SDK. Si algo de eso se rompe, se ve en la
pantalla a los diez segundos de arrancar.
