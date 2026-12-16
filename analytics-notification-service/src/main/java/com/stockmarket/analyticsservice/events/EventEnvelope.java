package com.stockmarket.analyticsservice.events;

import java.time.Instant;
import java.util.Map;

/**
 * Sobre común de todos los eventos (sección 4 del enunciado): identificador único, tipo, fecha y hora y los datos
 * de negocio en {@code payload}. Llega igual por HTTP ({@code POST /internal/v1/events}) que llegaría por el bus.
 */
public record EventEnvelope(String eventId, String eventType, Instant occurredAt, Map<String, Object> payload) {
}
