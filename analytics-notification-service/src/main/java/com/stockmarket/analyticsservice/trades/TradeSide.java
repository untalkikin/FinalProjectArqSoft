package com.stockmarket.analyticsservice.trades;

import java.util.Locale;
import java.util.Optional;

/** Lado de la operación. Acepta los valores del contrato (BUY/SELL) y sus equivalentes en español del CSV. */
public enum TradeSide {
    BUY,
    SELL;

    public static Optional<TradeSide> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "BUY", "COMPRA", "C" -> Optional.of(BUY);
            case "SELL", "VENTA", "V" -> Optional.of(SELL);
            default -> Optional.empty();
        };
    }
}
