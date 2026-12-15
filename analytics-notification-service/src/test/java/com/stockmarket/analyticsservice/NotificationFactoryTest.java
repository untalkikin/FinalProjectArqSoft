package com.stockmarket.analyticsservice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.stockmarket.analyticsservice.events.PriceAlert;
import com.stockmarket.analyticsservice.notification.NotificationDraft;
import com.stockmarket.analyticsservice.notification.NotificationFactory;
import com.stockmarket.analyticsservice.notification.NotificationType;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Texto y destinatario de las notificaciones. */
class NotificationFactoryTest {

    private static final UUID USER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private final NotificationFactory factory = new NotificationFactory();

    private static TradeRecord trade(TradeSide side, String status) {
        return new TradeRecord("ord-7", USER.toString(), "AAPL", side, 10, new BigDecimal("150.255"), status,
                Instant.parse("2026-12-01T15:00:00Z"), TradeRecord.Source.LIVE_EVENT);
    }

    @Test
    void executedBuyOrder() {
        NotificationDraft draft = factory.orderExecuted("evt-1", trade(TradeSide.BUY, "EXECUTED"));

        assertEquals(USER, draft.userId());
        assertEquals(NotificationType.ORDER_EXECUTED, draft.type());
        assertEquals("Orden ejecutada: AAPL", draft.title());
        assertEquals("Tu orden de compra de 10 AAPL se ejecutó a 150.26 (total 1502.55). Orden ord-7.",
                draft.message());
        assertEquals("evt-1", draft.sourceEventId());
        assertEquals("AAPL", draft.symbol());
    }

    @Test
    void executedSellOrderSaysVenta() {
        assertEquals(true, factory.orderExecuted("evt-2", trade(TradeSide.SELL, "EXECUTED"))
                .message().startsWith("Tu orden de venta"));
    }

    @Test
    void nonExecutedOrderIsNotNotified() {
        assertThrows(IllegalArgumentException.class,
                () -> factory.orderExecuted("evt-3", trade(TradeSide.BUY, "PENDING")));
    }

    @Test
    void priceAlert() {
        NotificationDraft draft = factory.priceAlert("evt-4",
                new PriceAlert("TSLA", new BigDecimal("251"), new BigDecimal("250.5"), USER));

        assertEquals(NotificationType.PRICE_ALERT, draft.type());
        assertEquals("Alerta de precio: TSLA", draft.title());
        assertEquals("TSLA alcanzó 251.00 (precio objetivo 250.50).", draft.message());
    }
}
