package com.stockmarket.analyticsservice.notification;

import com.stockmarket.analyticsservice.events.PriceAlert;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Reglas para construir el texto de las notificaciones. Clase pura (sin Spring). */
public final class NotificationFactory {

    public NotificationDraft orderExecuted(String eventId, TradeRecord trade) {
        if (!trade.isExecuted()) {
            throw new IllegalArgumentException("Solo se notifica una orden en estado EXECUTED");
        }
        String operation = trade.side() == TradeSide.BUY ? "compra" : "venta";
        String message = "Tu orden de %s de %d %s se ejecutó a %s (total %s). Orden %s."
                .formatted(operation, trade.quantity(), trade.symbol(), money(trade.executionPrice()),
                        money(trade.amount()), trade.orderId());
        return new NotificationDraft(UUID.fromString(trade.userId()), NotificationType.ORDER_EXECUTED,
                "Orden ejecutada: " + trade.symbol(), message, trade.symbol(), eventId);
    }

    public NotificationDraft priceAlert(String eventId, PriceAlert alert) {
        String message = "%s alcanzó %s (precio objetivo %s)."
                .formatted(alert.symbol(), money(alert.currentPrice()), money(alert.targetPrice()));
        return new NotificationDraft(alert.userId(), NotificationType.PRICE_ALERT,
                "Alerta de precio: " + alert.symbol(), message, alert.symbol(), eventId);
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
