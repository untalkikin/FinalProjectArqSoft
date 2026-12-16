package com.stockmarket.portfolioservice.portfolio;

import java.util.List;

/** Resultado del cálculo: posiciones ordenadas por valor actual (descendente) y totales. */
public record PortfolioValuation(List<PositionValuation> positions, PortfolioTotals totals) {
}
