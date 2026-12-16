package com.stockmarket.portfolioservice.portfolio;

import com.stockmarket.portfolioservice.market.MarketPriceClient;
import com.stockmarket.portfolioservice.market.MarketQuote;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Consulta de portafolio enriquecida.
 *
 * <ol>
 *   <li>Lee las posiciones abiertas del usuario (símbolo, cantidad, precio promedio).</li>
 *   <li>Pide el precio actual de esos símbolos al Market Service (o al mock acordado) en <b>una sola llamada</b>.</li>
 *   <li>Calcula con {@link PortfolioCalculator} y ordena por valor actual.</li>
 * </ol>
 * No hay transacción abierta mientras se espera al Market Service. Si no llegan todos los precios se responde 503
 * {@code MARKET_UNAVAILABLE}: nunca se muestra un portafolio a medias o con precios inventados.
 */
@Service
public class PortfolioService {

    private final PositionRepository positions;
    private final MarketPriceClient market;
    private final Clock clock;

    public PortfolioService(PositionRepository positions, MarketPriceClient market, Clock clock) {
        this.positions = positions;
        this.market = market;
        this.clock = clock;
    }

    public PortfolioResponse valuation(UUID userId) {
        List<Holding> holdings = positions.findOpenByUserId(userId).stream().map(Position::toHolding).toList();

        Map<String, MarketQuote> quotes = market.currentPrices(holdings.stream().map(Holding::symbol).toList());
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        quotes.forEach((symbol, quote) -> prices.put(symbol, quote.currentPrice()));

        PortfolioValuation valuation = PortfolioCalculator.value(holdings, prices);
        List<PortfolioResponse.ValuedPosition> enriched = valuation.positions().stream()
                .map(v -> PortfolioResponse.ValuedPosition.of(v, quotes.get(v.symbol()).timestamp()))
                .toList();
        return new PortfolioResponse(userId, OffsetDateTime.now(clock), market.source(), enriched,
                valuation.totals());
    }
}
