package com.stockmarket.portfolioservice.portfolio;

import java.math.BigDecimal;

/** Totales del portafolio. {@code returnPercent} se calcula sobre las sumas, no promediando las posiciones. */
public record PortfolioTotals(BigDecimal costBasis,
                              BigDecimal marketValue,
                              BigDecimal unrealizedPnL,
                              BigDecimal returnPercent) {
}
