package com.stockmarket.portfolioservice.market;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Precio actual de una acción. Campos mínimos del contrato Market → Portfolio ({@code symbol},
 * {@code currentPrice}, {@code timestamp}); el resto de la cotización del Market Service se ignora.
 */
public record MarketQuote(String symbol, BigDecimal currentPrice, OffsetDateTime timestamp) {
}
