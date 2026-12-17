[← Documentación](../README.md)

# Debug dinámico via Actuator

Esta guía explica cómo activar el nivel `DEBUG` en un paquete específico sin reiniciar el pod. Sigue el protocolo de la plataforma para diagnóstico de incidentes.

## Contexto

`DEBUG` está apagado por default en todos los servicios de la plataforma. La razón es doble:

- Un log `DEBUG` puede exponer payloads con datos personales.
- Un log `DEBUG` genera volumen alto en Cloud Logging y aumenta el costo.

Cuando un incidente en producción requiere ver el detalle interno de una operación, Spring Boot Actuator permite subir el nivel de un logger específico en caliente. La aplicación no se reinicia. El cambio dura hasta que se revierte o hasta que el pod se recicla.

## Requisito de configuración

El endpoint `loggers` de Actuator debe estar expuesto. Agregar en `application.yaml`:

```yaml
management:
  endpoints:
    web:
      exposure:
        include: [ "health", "info", "metrics", "loggers" ]
```

Si el servicio usa `management.server.port` para separar el puerto de management, el endpoint queda en ese puerto. Ver [../integracion/kubernetes.md](../integracion/kubernetes.md) para la configuración de puertos.

Verificar que el endpoint responde:

```powershell
curl.exe http://srv-integracion:8081/actuator/loggers/cl.miempresa.integracion
```

Debe devolver un JSON con `configuredLevel` y `effectiveLevel`.

## Protocolo corporativo

El corporativo requiere el siguiente flujo para activar `DEBUG` en producción:

1. Abrir un ticket de incidente (Infraestructura, SRE o Manager).
2. Obtener aprobación explícita antes de activar.
3. Activar el nivel `DEBUG` en el paquete acotado que interesa investigar.
4. Reproducir el caso o esperar la próxima ocurrencia.
5. Capturar la evidencia relevante (correlación, timestamp, mensajes).
6. Volver el nivel a `INFO` inmediatamente después de capturar.
7. Cerrar el ticket con la evidencia y la causa raíz.

### Flujo del protocolo

```mermaid
flowchart TD
    A[Incidente en produccion] --> B{Requiere DEBUG?}
    B -->|No| C[Diagnostico con INFO/WARN/ERROR]
    B -->|Si| D[Abrir ticket SRE]
    D --> E[Aprobacion Manager/SRE]
    E --> F[POST /actuator/loggers/paquete<br/>configuredLevel=DEBUG]
    F --> G[Reproducir caso<br/>o esperar ocurrencia]
    G --> H[Capturar evidencia:<br/>correlacionId, timestamp, logs]
    H --> I[POST /actuator/loggers/paquete<br/>configuredLevel=INFO]
    I --> J[Cerrar ticket con causa raiz]
```

## Activar `DEBUG`

Un `POST` al endpoint `loggers` con el nombre del paquete cambia el nivel:

```powershell
curl.exe -X POST "http://srv-integracion:8081/actuator/loggers/cl.miempresa.integracion" `
  -H "Content-Type: application/json" `
  -d '{\"configuredLevel\": \"DEBUG\"}'
```

Respuesta `HTTP 204 No Content`. El cambio aplica en el próximo log emitido.

## Desactivar `DEBUG`

Volver al nivel `INFO` con el mismo endpoint:

```powershell
curl.exe -X POST "http://srv-integracion:8081/actuator/loggers/cl.miempresa.integracion" `
  -H "Content-Type: application/json" `
  -d '{\"configuredLevel\": \"INFO\"}'
```

Alternativa: enviar `configuredLevel: null` restaura el nivel definido en `application.yaml`.

## Ejemplo end-to-end

Un bug en producción: el servicio `srv-integracion` responde `HTTP 200` pero el destino reporta que el archivo llega vacío. El paquete de integración es `cl.miempresa.integracion`.

Paso 1: abrir ticket, obtener aprobación.

Paso 2: activar `DEBUG` en el paquete.

```powershell
curl.exe -X POST "http://srv-integracion:8081/actuator/loggers/cl.miempresa.integracion" `
  -H "Content-Type: application/json" `
  -d '{\"configuredLevel\": \"DEBUG\"}'
```

Paso 3: reproducir. El próximo envío emite los logs `DEBUG` con el tamaño del payload y la ruta SFTP.

Paso 4: buscar por correlación en Cloud Logging.

```
jsonPayload.mdc.X-CORRELACION-ID = "CORR-550e8400-e29b-41d4-a716-446655440000"
severity = "DEBUG"
```

Paso 5: identificar la causa. En este ejemplo, el buffer se cierra antes del `flush`.

Paso 6: desactivar `DEBUG`.

```powershell
curl.exe -X POST "http://srv-integracion:8081/actuator/loggers/cl.miempresa.integracion" `
  -H "Content-Type: application/json" `
  -d '{\"configuredLevel\": \"INFO\"}'
```

Paso 7: cerrar ticket con la evidencia.

## Warnings críticos

### `DEBUG` olvidado activo

Un `DEBUG` activo por más de una hora satura el disco del pod y multiplica el costo de Cloud Logging. Un servicio con 100 rps y payload de 2 KB genera 200 KB/s de logs adicionales. En una jornada, eso son gigabytes.

Buenas prácticas:

- El ticket debe fijar un TTL explícito (ejemplo: 30 minutos).
- El SRE que activa debe agendar el recordatorio para desactivar.
- Un dashboard de Cloud Monitoring debe alertar cuando el volumen de logs `DEBUG` supera un umbral.
- Alternativa: reciclar el pod. El nivel vuelve al valor de `application.yaml`.

### Nunca `DEBUG` en `root`

```powershell
# NUNCA hacer esto en produccion
curl.exe -X POST "http://srv-integracion:8081/actuator/loggers/ROOT" `
  -d '{\"configuredLevel\": \"DEBUG\"}'
```

`ROOT` incluye todas las bibliotecas de terceros: Hibernate, Netty, Tomcat, HTTP clients. El volumen es imposible de manejar y las líneas útiles quedan enterradas.

Siempre activar `DEBUG` en el paquete más acotado posible. Empezar por la clase o subpaquete específico:

```
cl.miempresa.integracion.envio.EnviadorArchivo   # una clase
cl.miempresa.integracion.envio                    # un subpaquete
cl.miempresa.integracion                        # ultimo recurso
```

### `DEBUG` en paquetes con `@PII`

Si el paquete que se activa contiene `@ObservedField` con datos personales, verificar antes que el masking esté configurado. Un `DEBUG` puede exponer el valor crudo si el bundle correspondiente no está activo. Ver [../funcionalidades/masking-pii.md](../funcionalidades/masking-pii.md).

## Vínculos

- Diagnosticar problemas comunes: [troubleshooting.md](troubleshooting.md).
- Configurar puertos de management y probes: [../integracion/kubernetes.md](../integracion/kubernetes.md).
- Jerarquía de niveles y buenas prácticas: [niveles-de-log.md](niveles-de-log.md).
