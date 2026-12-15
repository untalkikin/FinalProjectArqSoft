package com.stockmarket.marketservice.simulator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Random;

/**
 * Paseo aleatorio: en cada tick el precio cambia un porcentaje uniforme en {@code [-maxStepPercent, +maxStepPercent]},
 * se redondea a 2 decimales y nunca baja de {@code minPrice}. Con una semilla fija la secuencia es reproducible.
 */
public class RandomWalkPriceModel implements PriceModel {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final double maxStepPercent;
    private final BigDecimal minPrice;
    private final Random random;

    public RandomWalkPriceModel(BigDecimal maxStepPercent, BigDecimal minPrice, Random random) {
        if (maxStepPercent.signum() <= 0) {
            throw new IllegalArgumentException("maxStepPercent debe ser positivo");
        }
        this.maxStepPercent = maxStepPercent.doubleValue();
        this.minPrice = minPrice.setScale(2, RoundingMode.HALF_UP);
        this.random = random;
    }

    @Override
    public BigDecimal nextPrice(String symbol, BigDecimal currentPrice) {
        double stepPercent = (random.nextDouble() * 2 - 1) * maxStepPercent;
        BigDecimal factor = BigDecimal.ONE.add(BigDecimal.valueOf(stepPercent).divide(HUNDRED));
        BigDecimal next = currentPrice.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        return next.compareTo(minPrice) < 0 ? minPrice : next;
    }
}
