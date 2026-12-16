package com.stockmarket.portfolioservice.portfolio;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Consulta de portafolio enriquecida: cada posición con su valor actual y su rendimiento, ordenadas por valor actual
 * (mayor primero), más los totales del portafolio.
 *
 * @param priceSource {@code MARKET_SERVICE} (precios del Market Service) o {@code MOCK} (mock acordado)
 */
public record PortfolioResponse(UUID userId,
                                OffsetDateTime valuedAt,
                                String priceSource,
                                List<ValuedPosition> positions,
                                PortfolioTotals totals) {

    /**
     * Posición valorada.
     *
     * @param priceTimestamp momento de la cotización usada (el {@code timestamp} del Market Service)
     */
    public record ValuedPosition(String symbol,
                                 long quantity,
                                 BigDecimal averagePrice,
                                 BigDecimal currentPrice,
                                 OffsetDateTime priceTimestamp,
                                 BigDecimal costBasis,
                                 BigDecimal marketValue,
                                 BigDecimal unrealizedPnL,
                                 BigDecimal returnPercent,
                                 BigDecimal weightPercent) {

        static ValuedPosition of(PositionValuation v, OffsetDateTime priceTimestamp) {
            return new ValuedPosition(v.symbol(), v.quantity(), v.averagePrice(), v.currentPrice(), priceTimestamp,
                    v.costBasis(), v.marketValue(), v.unrealizedPnL(), v.returnPercent(), v.weightPercent());
        }
    }
}
