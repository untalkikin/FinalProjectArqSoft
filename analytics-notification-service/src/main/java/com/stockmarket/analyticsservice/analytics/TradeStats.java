package com.stockmarket.analyticsservice.analytics;

import com.stockmarket.analyticsservice.trades.TradeRecord;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Valor intermedio del MapReduce y resultado de reduce: número de operaciones, acciones negociadas e importe.
 * Es asociativo y conmutativo, así que reduce puede sumar en cualquier orden (igual que un combiner).
 */
public record TradeStats(long operations, long quantity, BigDecimal amount) {

    public static final TradeStats ZERO = new TradeStats(0, 0, BigDecimal.ZERO);

    public static TradeStats of(TradeRecord trade) {
        return new TradeStats(1, trade.quantity(), trade.amount());
    }

    public TradeStats plus(TradeStats other) {
        return new TradeStats(operations + other.operations, quantity + other.quantity, amount.add(other.amount));
    }

    /** Importe redondeado a 2 decimales para la respuesta. */
    public BigDecimal roundedAmount() {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
}
