package com.stockmarket.portfolioservice.portfolio;

import java.math.BigDecimal;

/**
 * Posición valorada con el precio actual. {@code weightPercent} es la participación de la posición en el valor total
 * del portafolio.
 */
public record PositionValuation(String symbol,
                                long quantity,
                                BigDecimal averagePrice,
                                BigDecimal currentPrice,
                                BigDecimal costBasis,
                                BigDecimal marketValue,
                                BigDecimal unrealizedPnL,
                                BigDecimal returnPercent,
                                BigDecimal weightPercent) {

    PositionValuation withWeight(BigDecimal weight) {
        return new PositionValuation(symbol, quantity, averagePrice, currentPrice, costBasis, marketValue,
                unrealizedPnL, returnPercent, weight);
    }
}
