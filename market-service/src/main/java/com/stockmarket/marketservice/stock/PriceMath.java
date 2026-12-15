package com.stockmarket.marketservice.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Cálculos de precios (sin dependencias de Spring, para probarlos de forma aislada). */
public final class PriceMath {

    /** Todos los precios del mercado simulado usan 2 decimales. */
    public static final int PRICE_SCALE = 2;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PriceMath() {
    }

    public static BigDecimal price(BigDecimal value) {
        return value.setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }

    /** Variación absoluta {@code current - reference}. */
    public static BigDecimal change(BigDecimal current, BigDecimal reference) {
        return price(current.subtract(reference));
    }

    /** Variación porcentual {@code (current - reference) / reference * 100}, con 2 decimales (HALF_UP). */
    public static BigDecimal changePercent(BigDecimal current, BigDecimal reference) {
        if (reference.signum() <= 0) {
            throw new IllegalArgumentException("El precio de referencia debe ser positivo");
        }
        return current.subtract(reference)
                .multiply(HUNDRED)
                .divide(reference, PRICE_SCALE, RoundingMode.HALF_UP);
    }
}
