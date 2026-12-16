package com.stockmarket.analyticsservice.events;

import java.math.BigDecimal;
import java.util.UUID;

/** Datos del contrato Market → Alertas: {@code symbol, currentPrice, targetPrice, userId}. */
public record PriceAlert(String symbol, BigDecimal currentPrice, BigDecimal targetPrice, UUID userId) {
}
