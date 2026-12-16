package com.stockmarket.portfolioservice.portfolio;

import java.math.BigDecimal;

/** Posición tal como se guarda: símbolo, cantidad y precio promedio de adquisición. */
public record Holding(String symbol, long quantity, BigDecimal averagePrice) {

    public Holding {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("El símbolo es obligatorio");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("La cantidad no puede ser negativa");
        }
        if (averagePrice == null || averagePrice.signum() < 0) {
            throw new IllegalArgumentException("El precio promedio debe ser mayor o igual a cero");
        }
    }
}
