package com.stockmarket.analyticsservice.events;

import java.util.Optional;

/**
 * Tipos de evento que consume el servicio.
 * <ul>
 *   <li>{@link #ORDER_EXECUTED} y {@link #ORDER_STATUS_CHANGED}: contrato Order → Analytics/Notification. Solo
 *       los que traen {@code status = EXECUTED} cuentan en el resumen y generan notificación; el resto se marca
 *       como procesado y se ignora.</li>
 *   <li>{@link #PRICE_ALERT_TRIGGERED}: contrato Market → Alertas. Genera notificación.</li>
 * </ul>
 */
public enum EventType {
    ORDER_EXECUTED,
    ORDER_STATUS_CHANGED,
    PRICE_ALERT_TRIGGERED;

    public boolean isOrderEvent() {
        return this == ORDER_EXECUTED || this == ORDER_STATUS_CHANGED;
    }

    public static Optional<EventType> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(raw.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
