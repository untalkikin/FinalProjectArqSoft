package com.stockmarket.analyticsservice.events;

import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Valida el sobre y convierte el {@code payload} de cada tipo de evento en objetos del dominio. Reúne todos los
 * errores de una vez para devolverlos juntos en el 400. Clase pura (sin Spring).
 */
public final class EventPayloads {

    public static final int MAX_EVENT_ID_LENGTH = 100;
    public static final int MAX_SYMBOL_LENGTH = 15;

    private EventPayloads() {
    }

    /** Comprueba el sobre y devuelve el tipo de evento. */
    public static EventType validateEnvelope(EventEnvelope envelope) {
        if (envelope == null) {
            throw new EventValidationException("body", "el cuerpo es obligatorio");
        }
        List<FieldError> errors = new ArrayList<>();
        if (envelope.eventId() == null || envelope.eventId().isBlank()) {
            errors.add(new FieldError("eventId", "es obligatorio"));
        } else if (envelope.eventId().length() > MAX_EVENT_ID_LENGTH) {
            errors.add(new FieldError("eventId", "máximo " + MAX_EVENT_ID_LENGTH + " caracteres"));
        }
        EventType type = EventType.parse(envelope.eventType()).orElse(null);
        if (type == null) {
            errors.add(new FieldError("eventType", "tipo no soportado: '" + envelope.eventType()
                    + "'. Valores admitidos: ORDER_EXECUTED, ORDER_STATUS_CHANGED, PRICE_ALERT_TRIGGERED"));
        }
        if (envelope.occurredAt() == null) {
            errors.add(new FieldError("occurredAt", "es obligatorio (ISO-8601)"));
        }
        if (envelope.payload() == null) {
            errors.add(new FieldError("payload", "es obligatorio"));
        }
        if (!errors.isEmpty()) {
            throw new EventValidationException(errors);
        }
        return type;
    }

    /**
     * Contrato Order → Analytics/Notification: {@code orderId, userId, symbol, side, quantity, executionPrice,
     * status}. {@code executedAt} es opcional; si falta se usa {@code occurredAt} del sobre.
     * {@code executionPrice} solo es obligatorio si la orden está ejecutada.
     */
    public static OrderEvent toOrderEvent(Map<String, Object> payload, Instant occurredAt) {
        List<FieldError> errors = new ArrayList<>();
        String orderId = text(payload, "orderId", 100, errors);
        UUID userId = uuid(payload, "userId", errors);
        String symbol = text(payload, "symbol", MAX_SYMBOL_LENGTH, errors);
        String status = text(payload, "status", 20, errors);
        TradeSide side = null;
        String sideRaw = text(payload, "side", 10, errors);
        if (sideRaw != null) {
            side = TradeSide.parse(sideRaw).orElse(null);
            if (side == null) {
                errors.add(new FieldError("payload.side", "debe ser BUY o SELL"));
            }
        }
        Long quantity = positiveInteger(payload, "quantity", errors);
        boolean executed = status != null && TradeRecord.STATUS_EXECUTED.equals(status.toUpperCase(Locale.ROOT));
        BigDecimal price = executed || payload.get("executionPrice") != null
                ? positiveDecimal(payload, "executionPrice", errors) : null;
        Instant executedAt = optionalInstant(payload, "executedAt", errors);
        if (!errors.isEmpty()) {
            throw new EventValidationException(errors);
        }
        String normalizedStatus = status.toUpperCase(Locale.ROOT);
        if (!executed) {
            // PENDING, CANCELLED...: no cuenta en el resumen ni genera notificación.
            return new OrderEvent(orderId, userId, normalizedStatus, null);
        }
        return new OrderEvent(orderId, userId, normalizedStatus, new TradeRecord(orderId, userId.toString(), symbol,
                side, quantity, price, normalizedStatus, executedAt != null ? executedAt : occurredAt,
                TradeRecord.Source.LIVE_EVENT));
    }

    /**
     * Evento de orden ya validado.
     *
     * @param executedTrade la operación si {@code status = EXECUTED}; {@code null} en cualquier otro estado
     */
    public record OrderEvent(String orderId, UUID userId, String status, TradeRecord executedTrade) {
        public boolean isExecuted() {
            return executedTrade != null;
        }
    }

    /** Contrato Market → Alertas: {@code symbol, currentPrice, targetPrice, userId}. */
    public static PriceAlert toPriceAlert(Map<String, Object> payload) {
        List<FieldError> errors = new ArrayList<>();
        String symbol = text(payload, "symbol", MAX_SYMBOL_LENGTH, errors);
        BigDecimal current = positiveDecimal(payload, "currentPrice", errors);
        BigDecimal target = positiveDecimal(payload, "targetPrice", errors);
        UUID userId = uuid(payload, "userId", errors);
        if (!errors.isEmpty()) {
            throw new EventValidationException(errors);
        }
        return new PriceAlert(symbol.toUpperCase(Locale.ROOT), current, target, userId);
    }

    private static String text(Map<String, Object> payload, String field, int maxLength, List<FieldError> errors) {
        Object value = payload.get(field);
        if (value == null || value.toString().isBlank()) {
            errors.add(new FieldError("payload." + field, "es obligatorio"));
            return null;
        }
        String text = value.toString().trim();
        if (text.length() > maxLength) {
            errors.add(new FieldError("payload." + field, "máximo " + maxLength + " caracteres"));
            return null;
        }
        return text;
    }

    private static UUID uuid(Map<String, Object> payload, String field, List<FieldError> errors) {
        String text = text(payload, field, 36, errors);
        if (text == null) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            errors.add(new FieldError("payload." + field, "debe ser un UUID (claim user_id del User Service)"));
            return null;
        }
    }

    private static Long positiveInteger(Map<String, Object> payload, String field, List<FieldError> errors) {
        BigDecimal number = decimal(payload, field, errors);
        if (number == null) {
            return null;
        }
        try {
            long value = number.longValueExact();
            if (value <= 0) {
                errors.add(new FieldError("payload." + field, "debe ser mayor que 0"));
                return null;
            }
            return value;
        } catch (ArithmeticException e) {
            errors.add(new FieldError("payload." + field, "debe ser un número entero"));
            return null;
        }
    }

    private static BigDecimal positiveDecimal(Map<String, Object> payload, String field, List<FieldError> errors) {
        BigDecimal number = decimal(payload, field, errors);
        if (number != null && number.signum() <= 0) {
            errors.add(new FieldError("payload." + field, "debe ser mayor que 0"));
            return null;
        }
        return number;
    }

    private static BigDecimal decimal(Map<String, Object> payload, String field, List<FieldError> errors) {
        Object value = payload.get(field);
        if (value == null || value.toString().isBlank()) {
            errors.add(new FieldError("payload." + field, "es obligatorio"));
            return null;
        }
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            errors.add(new FieldError("payload." + field, "debe ser numérico"));
            return null;
        }
    }

    private static Instant optionalInstant(Map<String, Object> payload, String field, List<FieldError> errors) {
        Object value = payload.get(field);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value.toString().trim()).toInstant();
        } catch (DateTimeParseException e) {
            errors.add(new FieldError("payload." + field, "debe ser ISO-8601 con zona, p. ej. 2026-12-01T15:00:00Z"));
            return null;
        }
    }
}
