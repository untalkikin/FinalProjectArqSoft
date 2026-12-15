package com.stockmarket.analyticsservice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stockmarket.analyticsservice.events.EventEnvelope;
import com.stockmarket.analyticsservice.events.EventPayloads;
import com.stockmarket.analyticsservice.events.EventType;
import com.stockmarket.analyticsservice.events.EventValidationException;
import com.stockmarket.analyticsservice.events.FieldError;
import com.stockmarket.analyticsservice.events.PriceAlert;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Validación de los contratos Order → Analytics/Notification y Market → Alertas. */
class EventPayloadsTest {

    private static final String USER = "11111111-1111-4111-8111-111111111111";
    private static final Instant OCCURRED = Instant.parse("2026-12-01T15:00:00Z");

    private static Map<String, Object> order(String status) {
        Map<String, Object> p = new HashMap<>();
        p.put("orderId", "ord-1");
        p.put("userId", USER);
        p.put("symbol", "aapl");
        p.put("side", "BUY");
        p.put("quantity", 10);
        p.put("executionPrice", new BigDecimal("150.25"));
        p.put("status", status);
        return p;
    }

    private static List<String> fields(EventValidationException ex) {
        return ex.getErrors().stream().map(FieldError::field).toList();
    }

    @Test
    void executedOrderBecomesTrade() {
        EventPayloads.OrderEvent event = EventPayloads.toOrderEvent(order("EXECUTED"), OCCURRED);

        assertTrue(event.isExecuted());
        assertEquals("AAPL", event.executedTrade().symbol());
        assertEquals(TradeSide.BUY, event.executedTrade().side());
        assertEquals(10, event.executedTrade().quantity());
        assertEquals(OCCURRED, event.executedTrade().executedAt());
        assertEquals(UUID.fromString(USER), event.userId());
    }

    @Test
    void executedAtInPayloadWinsOverOccurredAt() {
        Map<String, Object> p = order("EXECUTED");
        p.put("executedAt", "2026-11-30T10:00:00Z");

        assertEquals(Instant.parse("2026-11-30T10:00:00Z"),
                EventPayloads.toOrderEvent(p, OCCURRED).executedTrade().executedAt());
    }

    @Test
    void nonExecutedOrderIsValidButHasNoTradeAndNeedsNoPrice() {
        Map<String, Object> p = order("cancelled");
        p.remove("executionPrice");

        EventPayloads.OrderEvent event = EventPayloads.toOrderEvent(p, OCCURRED);

        assertFalse(event.isExecuted());
        assertNull(event.executedTrade());
        assertEquals("CANCELLED", event.status());
    }

    @Test
    void allErrorsAreReportedTogether() {
        Map<String, Object> p = new HashMap<>();
        p.put("userId", "ana");
        p.put("side", "HOLD");
        p.put("quantity", "2.5");
        p.put("executionPrice", -3);
        p.put("status", "EXECUTED");

        EventValidationException ex = assertThrows(EventValidationException.class,
                () -> EventPayloads.toOrderEvent(p, OCCURRED));

        assertEquals(List.of("payload.orderId", "payload.userId", "payload.symbol", "payload.side",
                "payload.quantity", "payload.executionPrice"), fields(ex));
    }

    @Test
    void executedOrderWithoutPriceIsInvalid() {
        Map<String, Object> p = order("EXECUTED");
        p.remove("executionPrice");

        EventValidationException ex = assertThrows(EventValidationException.class,
                () -> EventPayloads.toOrderEvent(p, OCCURRED));
        assertEquals(List.of("payload.executionPrice"), fields(ex));
    }

    @Test
    void priceAlertPayload() {
        PriceAlert alert = EventPayloads.toPriceAlert(Map.of("symbol", "tsla", "currentPrice", "250.10",
                "targetPrice", 250, "userId", USER));

        assertEquals("TSLA", alert.symbol());
        assertEquals(new BigDecimal("250.10"), alert.currentPrice());
        assertEquals(UUID.fromString(USER), alert.userId());
    }

    @Test
    void priceAlertMissingFields() {
        EventValidationException ex = assertThrows(EventValidationException.class,
                () -> EventPayloads.toPriceAlert(Map.of("symbol", "TSLA")));
        assertEquals(List.of("payload.currentPrice", "payload.targetPrice", "payload.userId"), fields(ex));
    }

    @Test
    void envelopeValidation() {
        assertEquals(EventType.ORDER_EXECUTED, EventPayloads.validateEnvelope(
                new EventEnvelope("e-1", "ORDER_EXECUTED", OCCURRED, Map.of())));

        EventValidationException ex = assertThrows(EventValidationException.class,
                () -> EventPayloads.validateEnvelope(new EventEnvelope(" ", "ORDER_DELETED", null, null)));
        assertEquals(List.of("eventId", "eventType", "occurredAt", "payload"), fields(ex));

        assertThrows(EventValidationException.class, () -> EventPayloads.validateEnvelope(
                new EventEnvelope("x".repeat(101), "ORDER_EXECUTED", OCCURRED, Map.of())));
        assertThrows(EventValidationException.class, () -> EventPayloads.validateEnvelope(null));
    }
}
