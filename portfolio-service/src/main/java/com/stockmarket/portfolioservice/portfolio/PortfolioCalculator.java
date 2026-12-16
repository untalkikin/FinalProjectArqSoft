package com.stockmarket.portfolioservice.portfolio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Cálculos del rendimiento del portafolio (sin dependencias de Spring, para probarlos de forma aislada).
 *
 * <pre>
 * costBasis      = quantity × averagePrice
 * marketValue    = quantity × currentPrice
 * unrealizedPnL  = marketValue − costBasis
 * returnPercent  = unrealizedPnL / costBasis × 100
 * weightPercent  = marketValue / Σ marketValue × 100
 * </pre>
 *
 * Importes con 2 decimales y porcentajes con 2 decimales (HALF_UP), como el Market Service. La ganancia y el
 * porcentaje se calculan sobre los importes ya redondeados, para que las cifras mostradas cuadren entre sí. El
 * rendimiento total se calcula sobre las sumas, no como promedio de los porcentajes de cada posición.
 */
public final class PortfolioCalculator {

    public static final int MONEY_SCALE = 2;
    public static final int PERCENT_SCALE = 2;
    /** El precio promedio guarda más decimales para no acumular error de redondeo entre compras. */
    public static final int AVERAGE_PRICE_SCALE = 4;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(MONEY_SCALE);
    private static final BigDecimal ZERO_PERCENT = BigDecimal.ZERO.setScale(PERCENT_SCALE);

    /** Orden del resumen: mayor valor actual primero; a igual valor, por símbolo. */
    static final Comparator<PositionValuation> BY_MARKET_VALUE_DESC =
            Comparator.comparing(PositionValuation::marketValue).reversed()
                    .thenComparing(PositionValuation::symbol);

    private PortfolioCalculator() {
    }

    /**
     * Valora las posiciones con los precios actuales y las ordena por valor actual (descendente).
     *
     * @throws IllegalArgumentException si falta el precio de algún símbolo o hay datos inválidos
     */
    public static PortfolioValuation value(List<Holding> holdings, Map<String, BigDecimal> currentPrices) {
        List<PositionValuation> positions = new ArrayList<>();
        for (Holding h : holdings) {
            BigDecimal price = currentPrices.get(h.symbol());
            if (price == null) {
                throw new IllegalArgumentException("Falta el precio actual de " + h.symbol());
            }
            positions.add(valuePosition(h, price));
        }

        BigDecimal totalCost = positions.stream().map(PositionValuation::costBasis)
                .reduce(ZERO_MONEY, BigDecimal::add);
        BigDecimal totalValue = positions.stream().map(PositionValuation::marketValue)
                .reduce(ZERO_MONEY, BigDecimal::add);

        List<PositionValuation> sorted = positions.stream()
                .map(p -> p.withWeight(percentOf(p.marketValue(), totalValue)))
                .sorted(BY_MARKET_VALUE_DESC)
                .toList();

        BigDecimal totalPnL = totalValue.subtract(totalCost);
        PortfolioTotals totals = new PortfolioTotals(totalCost, totalValue, totalPnL, percentOf(totalPnL, totalCost));
        return new PortfolioValuation(sorted, totals);
    }

    /** Valora una posición con su precio actual (el peso en el portafolio se completa en {@link #value}). */
    public static PositionValuation valuePosition(Holding h, BigDecimal currentPrice) {
        requireNonNegative(currentPrice, "El precio actual");
        BigDecimal quantity = BigDecimal.valueOf(h.quantity());
        BigDecimal costBasis = money(quantity.multiply(h.averagePrice()));
        BigDecimal marketValue = money(quantity.multiply(currentPrice));
        BigDecimal pnl = marketValue.subtract(costBasis);
        return new PositionValuation(h.symbol(), h.quantity(), money(h.averagePrice()), money(currentPrice),
                costBasis, marketValue, pnl, percentOf(pnl, costBasis), null);
    }

    /**
     * Precio promedio de adquisición tras una compra: {@code (q₁·p₁ + q₂·p₂) / (q₁ + q₂)}. Una venta no lo cambia.
     */
    public static BigDecimal averagePriceAfterBuy(long heldQuantity, BigDecimal heldAverage,
                                                  long boughtQuantity, BigDecimal buyPrice) {
        if (heldQuantity < 0 || boughtQuantity <= 0) {
            throw new IllegalArgumentException("Cantidades inválidas: tenencia " + heldQuantity
                    + ", compra " + boughtQuantity);
        }
        requireNonNegative(heldAverage, "El precio promedio");
        requireNonNegative(buyPrice, "El precio de compra");
        BigDecimal totalCost = heldAverage.multiply(BigDecimal.valueOf(heldQuantity))
                .add(buyPrice.multiply(BigDecimal.valueOf(boughtQuantity)));
        return totalCost.divide(BigDecimal.valueOf(heldQuantity + boughtQuantity), AVERAGE_PRICE_SCALE,
                RoundingMode.HALF_UP);
    }

    /** {@code part / whole × 100} con 2 decimales; 0.00 si {@code whole} es cero (portafolio vacío o costo nulo). */
    static BigDecimal percentOf(BigDecimal part, BigDecimal whole) {
        if (whole.signum() == 0) {
            return ZERO_PERCENT;
        }
        return part.multiply(HUNDRED).divide(whole, PERCENT_SCALE, RoundingMode.HALF_UP);
    }

    static BigDecimal money(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private static void requireNonNegative(BigDecimal value, String name) {
        if (value == null || value.signum() < 0) {
            throw new IllegalArgumentException(name + " debe ser mayor o igual a cero");
        }
    }
}
