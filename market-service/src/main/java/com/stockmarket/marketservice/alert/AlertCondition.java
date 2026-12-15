package com.stockmarket.marketservice.alert;

import java.math.BigDecimal;

/** Condición de disparo de una alerta de precio objetivo. */
public enum AlertCondition {
    /** Se dispara cuando el precio sube hasta el objetivo o lo supera ({@code precio >= objetivo}). */
    ABOVE,
    /** Se dispara cuando el precio baja hasta el objetivo o por debajo ({@code precio <= objetivo}). */
    BELOW;

    public boolean isMet(BigDecimal targetPrice, BigDecimal currentPrice) {
        int cmp = currentPrice.compareTo(targetPrice);
        return this == ABOVE ? cmp >= 0 : cmp <= 0;
    }

    /**
     * Condición por defecto cuando el usuario solo indica el precio objetivo: si el objetivo está por encima (o es
     * igual) del precio actual, espera una subida; si está por debajo, una bajada.
     */
    public static AlertCondition inferFrom(BigDecimal targetPrice, BigDecimal currentPrice) {
        return targetPrice.compareTo(currentPrice) >= 0 ? ABOVE : BELOW;
    }
}
