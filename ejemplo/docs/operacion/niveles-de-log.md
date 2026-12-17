[← Documentación](../README.md)

# Niveles de log

Esta guía explica cómo usar cada nivel de log en un servicio con `platform-observability-starter`. Sigue la jerarquía de niveles de la plataforma.

## Jerarquía de niveles

El ecosistema define cuatro niveles con roles fijos. Cada nivel tiene una audiencia y un tiempo de retención distinto.

| Nivel | Estado default | Uso |
|---|---|---|
| `INFO` | Siempre activo. | Hitos de negocio. Inicio y fin de proceso. Comunicaciones exitosas con sistemas externos. |
| `WARN` | Siempre activo. | Reintentos automáticos. Latencias sospechosas. Degradación sin caída. |
| `ERROR` | Siempre activo. | Fallos que requieren intervención manual o compensación. |
| `DEBUG` | Apagado. | Volcado de payloads. Estado interno técnico. Solo se activa temporalmente para diagnosticar un incidente. |

`INFO`, `WARN` y `ERROR` viajan a Cloud Logging en todo momento. `DEBUG` se activa por incidente y se apaga cuando termina la captura de evidencia. La activación se hace por Actuator y sigue el protocolo descrito en [debug-dinamico.md](debug-dinamico.md).

## Buenas prácticas

### Nombre de proceso e IDs de negocio viven en el MDC

El mensaje del log no debe cargar IDs. El MDC los propaga. Un ID como `X-CORRELACION-ID` o `idProcesoPlataforma` se indexa en Cloud Logging cuando entra por el MDC. Concatenarlo en el mensaje lo vuelve texto opaco.

Correcto:

```java
try (var alcance = ContextoObservabilidad.abrir(Map.of(
        CampoObservabilidad.CORRELACION_ID, "CORR-" + UUID.randomUUID(),
        CampoObservabilidad.ID_EVENTO, "EMISION_ARCHIVO_EXTERNO"))) {
    log.info("archivo enviado al destino");
}
```

Incorrecto:

```java
log.info("archivo enviado al destino correlacionId={} idEvento={}", correlacionId, idEvento);
```

Con `@ObservedProcess`, el aspecto abre el MDC por ti. El mensaje solo describe la operación.

### Un mensaje por hito, no un mensaje por línea

Un log `INFO` marca un hito. No emitir `INFO` por cada validación intermedia. Cada hito debe corresponder a una acción visible para negocio: recibí, procesé, envié, respondí.

### El nivel se elige por audiencia

- Un evento que un SRE debe revisar antes del turno siguiente es `WARN`.
- Un evento que dispara una alerta y despierta a alguien es `ERROR`.
- Un evento que negocio consulta al día siguiente para trazar una operación es `INFO`.

Si nadie va a mirar el log, no lo emitas.

## Ejemplo comparativo por nivel

Un caso de uso "envío de archivo a un sistema externo" produce esta secuencia:

```java
log.info("procesando archivo");                          // hito inicial
log.warn("primer intento a SFTP fallo, reintentando"); // reintento automatico
log.info("archivo enviado al destino");                    // hito final
log.error("timeout definitivo a SFTP tras 3 intentos"); // fallo real, requiere intervencion
log.debug("payload completo enviado: {}", payload);   // volcado, solo bajo protocolo DEBUG
```

Cloud Logging aplica los mismos filtros que el resto del ecosistema:

- `severity = "ERROR"` dispara alerta en Cloud Monitoring.
- `severity = "WARN"` alimenta el dashboard de estabilidad.
- `severity = "INFO"` con `X-ID-EVENTO` alimenta el conteo de transacciones de negocio.

## Anti-patrones

### `INFO` por cada request HTTP

Cada request llega con `X-CORRELACION-ID` en el MDC. Emitir `INFO "GET /procesos"` por request satura Cloud Logging sin agregar información. El tracing distribuido (spans OpenTelemetry) cubre esa visibilidad.

Si la aplicación necesita saber cuántos requests recibe un endpoint, usar métricas Micrometer (`http.server.requests`). No usar logs para contar.

### `DEBUG` con datos sensibles

Un log `DEBUG` con el payload crudo de un request expone RUT, correo, monto, número de tarjeta. Aunque `DEBUG` esté apagado en producción, el código queda en el binario y alguien puede activarlo. Un incidente puede filtrar datos personales a Cloud Logging.

Protocolo obligatorio:

- Anotar el campo con `@PII` para que el aspecto lo enmascare.
- Activar el bundle correspondiente: `plataforma.observabilidad.aspecto.mascara.bundles.rut-chileno: true`.
- Nunca loguear la entidad completa con `toString()`. Serializar los campos que interesan de forma explícita.

Detalles en [masking de PII](../funcionalidades/masking-pii.md).

### Duplicar `WARN` por reintento

Un `WARN` por reintento está bien. Un `WARN` por cada intento (1, 2, 3) satura. Emitir un `WARN` al primer fallo y un `ERROR` al fallo definitivo. Los intentos intermedios pueden ir a `DEBUG` si el equipo los necesita para diagnóstico.

### Ajustar el nivel `root` a `DEBUG`

Nunca subir el nivel del logger `root` a `DEBUG`. Deja bibliotecas de terceros escupiendo cientos de líneas por request. Siempre bajar el nivel en el paquete específico que se investiga. Ver [debug-dinamico.md](debug-dinamico.md).

## Configuración recomendada

En `application.yaml`:

```yaml
logging:
  level:
    root: INFO
    cl.miempresa: INFO
    org.hibernate: WARN
    org.springframework.web: INFO
```

`root` en `INFO` cubre el estándar corporativo. El paquete propio (`cl.miempresa`) también en `INFO`. Bibliotecas ruidosas como Hibernate en `WARN`.

## Vínculos

- Activar `DEBUG` temporalmente sin reiniciar el pod: [debug-dinamico.md](debug-dinamico.md).
- Enmascarar datos personales antes de que lleguen al log: [../funcionalidades/masking-pii.md](../funcionalidades/masking-pii.md).
- Cómo viajan los logs al backend por OTLP: [../integracion/otlp.md](../integracion/otlp.md).
