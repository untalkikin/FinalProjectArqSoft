package com.stockmarket.marketservice.simulator;

import java.math.BigDecimal;

/** Estrategia que calcula el siguiente precio simulado. Las pruebas la sustituyen por una determinista. */
public interface PriceModel {

    BigDecimal nextPrice(String symbol, BigDecimal currentPrice);
}
