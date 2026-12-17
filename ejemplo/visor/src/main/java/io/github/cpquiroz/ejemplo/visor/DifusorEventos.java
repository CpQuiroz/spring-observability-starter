package io.github.cpquiroz.ejemplo.visor;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Empuja a los navegadores conectados un aviso cada vez que llega telemetria nueva, via
 * Server-Sent Events. Sin polling: la pagina se entera en el momento.
 *
 * <p>El evento solo dice "hubo cambios"; el navegador pide el estado completo. Con el volumen
 * de un ejemplo (una traza, unos pocos spans) es mas simple y robusto que enviar deltas.
 */
@Component
public class DifusorEventos {

  private static final Logger log = LoggerFactory.getLogger(DifusorEventos.class);
  private static final long SIN_TIMEOUT = 0L;

  private final List<SseEmitter> suscriptores = new CopyOnWriteArrayList<>();

  public SseEmitter suscribir() {
    SseEmitter emitter = new SseEmitter(SIN_TIMEOUT);
    emitter.onCompletion(() -> suscriptores.remove(emitter));
    emitter.onTimeout(() -> suscriptores.remove(emitter));
    emitter.onError(error -> suscriptores.remove(emitter));
    suscriptores.add(emitter);
    enviar(emitter, "conectado");
    return emitter;
  }

  public void notificarCambio() {
    suscriptores.forEach(emitter -> enviar(emitter, "cambio"));
  }

  private void enviar(SseEmitter emitter, String evento) {
    try {
      emitter.send(SseEmitter.event().name(evento).data(String.valueOf(System.currentTimeMillis())));
    } catch (IOException | IllegalStateException desconectado) {
      // El navegador cerro la pestana: se descarta el emitter sin ruido.
      suscriptores.remove(emitter);
      log.debug("Suscriptor SSE desconectado: {}", desconectado.toString());
    }
  }
}
