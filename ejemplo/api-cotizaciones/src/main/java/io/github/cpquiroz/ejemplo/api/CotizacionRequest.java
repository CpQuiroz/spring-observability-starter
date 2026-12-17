package io.github.cpquiroz.ejemplo.api;

import io.github.cpquiroz.observability.mascara.PII;

/**
 * Solicitud de cotizacion.
 *
 * <p>El {@code rutCliente} esta anotado con {@link PII}: cuando un {@code @ObservedField}
 * apunta a esa property, el aspecto enmascara el valor antes de que llegue a cualquier log,
 * span o metrica. El codigo de negocio no hace nada al respecto.
 *
 * @param escenario controla el comportamiento de srv-procesos para el ejemplo:
 *     {@code feliz}, {@code lento}, {@code error}.
 */
public record CotizacionRequest(
    String folio,
    @PII String rutCliente,
    String institucion,
    long montoImponible,
    String escenario) {}
