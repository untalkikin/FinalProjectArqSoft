package com.stockmarket.marketservice.stock;

/** Elemento del catálogo de acciones. */
public record StockResponse(String symbol, String name, boolean simulated) {

    public static StockResponse from(Stock s) {
        return new StockResponse(s.getSymbol(), s.getName(), s.isSimulated());
    }
}
