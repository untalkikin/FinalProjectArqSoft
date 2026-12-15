package com.stockmarket.marketservice.stock;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Cotización actual. Incluye los campos del contrato Market → Order ({@code symbol}, {@code currentPrice},
 * {@code timestamp}). {@code change} y {@code changePercent} se calculan contra {@code openPrice} (primer precio de la
 * sesión del día).
 */
public record QuoteResponse(String symbol,
                            String name,
                            BigDecimal currentPrice,
                            BigDecimal previousPrice,
                            BigDecimal openPrice,
                            BigDecimal change,
                            BigDecimal changePercent,
                            OffsetDateTime timestamp) {

    public static QuoteResponse from(Stock s) {
        return new QuoteResponse(
                s.getSymbol(),
                s.getName(),
                PriceMath.price(s.getCurrentPrice()),
                PriceMath.price(s.getPreviousPrice()),
                PriceMath.price(s.getOpenPrice()),
                PriceMath.change(s.getCurrentPrice(), s.getOpenPrice()),
                PriceMath.changePercent(s.getCurrentPrice(), s.getOpenPrice()),
                s.getUpdatedAt());
    }
}
