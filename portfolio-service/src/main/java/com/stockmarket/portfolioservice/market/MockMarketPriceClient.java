package com.stockmarket.portfolioservice.market;

import com.stockmarket.portfolioservice.error.PortfolioException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Mock acordado" del PDF: precios fijos para demostrar el módulo sin el Market Service. Son los precios iniciales
 * ficticios del catálogo del Market Service (migración V2), así los dos módulos cuentan la misma historia.
 */
public class MockMarketPriceClient implements MarketPriceClient {

    public static final Map<String, BigDecimal> DEFAULT_PRICES = Map.of(
            "AAPL", new BigDecimal("190.00"),
            "MSFT", new BigDecimal("410.00"),
            "GOOGL", new BigDecimal("165.00"),
            "AMZN", new BigDecimal("180.00"),
            "TSLA", new BigDecimal("220.00"));

    private final Map<String, BigDecimal> prices;
    private final Clock clock;

    public MockMarketPriceClient(Map<String, BigDecimal> prices, Clock clock) {
        this.prices = Map.copyOf(prices);
        this.clock = clock;
    }

    @Override
    public Map<String, MarketQuote> currentPrices(Collection<String> symbols) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        Map<String, MarketQuote> result = new LinkedHashMap<>();
        for (String symbol : symbols) {
            BigDecimal price = prices.get(symbol);
            if (price == null) {
                throw PortfolioException.marketUnavailable("el mock no tiene precio para '" + symbol + "'");
            }
            result.put(symbol, new MarketQuote(symbol, price, now));
        }
        return result;
    }

    @Override
    public String source() {
        return "MOCK";
    }
}
