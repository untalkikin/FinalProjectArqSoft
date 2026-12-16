package com.stockmarket.portfolioservice.market;

import java.util.Collection;
import java.util.Map;

/**
 * Fuente de precios actuales (estrategia). {@link HttpMarketPriceClient} consulta el Market Service;
 * {@link MockMarketPriceClient} usa precios fijos acordados, para la demo aislada y las pruebas.
 */
public interface MarketPriceClient {

    /**
     * Precio actual de cada símbolo pedido, por símbolo.
     *
     * @throws com.stockmarket.portfolioservice.error.PortfolioException {@code MARKET_UNAVAILABLE} (503) si no se
     *         pueden obtener todos los precios. Nunca se devuelve un resultado parcial.
     */
    Map<String, MarketQuote> currentPrices(Collection<String> symbols);

    /** Origen de los precios, se informa en la respuesta: {@code MARKET_SERVICE} o {@code MOCK}. */
    String source();
}
