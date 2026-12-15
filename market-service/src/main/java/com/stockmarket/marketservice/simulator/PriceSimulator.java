package com.stockmarket.marketservice.simulator;

import com.stockmarket.marketservice.error.MarketException;
import com.stockmarket.marketservice.stock.PriceMath;
import com.stockmarket.marketservice.stock.QuoteResponse;
import com.stockmarket.marketservice.stock.QuoteService;
import com.stockmarket.marketservice.stock.Stock;
import com.stockmarket.marketservice.stock.StockRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Operaciones del simulador: un tick sobre todo el catálogo simulado y el precio controlado de una acción. */
@Service
public class PriceSimulator {

    private static final Logger log = LoggerFactory.getLogger(PriceSimulator.class);

    private final StockRepository stocks;
    private final PriceModel priceModel;
    private final PriceUpdateService updates;
    private final Clock clock;

    public PriceSimulator(StockRepository stocks, PriceModel priceModel, PriceUpdateService updates, Clock clock) {
        this.stocks = stocks;
        this.priceModel = priceModel;
        this.updates = updates;
        this.clock = clock;
    }

    public record TickResult(OffsetDateTime timestamp, int alertsTriggered, List<QuoteResponse> quotes) {
    }

    /** Un tick: nuevo precio para cada acción simulada. Todo o nada (una sola transacción). */
    @Transactional
    public TickResult tick() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<QuoteResponse> quotes = new ArrayList<>();
        int triggered = 0;
        for (Stock stock : stocks.findAllSimulatedForUpdate()) {
            BigDecimal next = priceModel.nextPrice(stock.getSymbol(), stock.getCurrentPrice());
            triggered += updates.apply(stock, next, now);
            quotes.add(QuoteResponse.from(stock));
        }
        log.debug("Tick: {} acciones, {} alertas disparadas", quotes.size(), triggered);
        return new TickResult(now, triggered, quotes);
    }

    /** Precio controlado (demostraciones y pruebas): fija el precio exacto de una acción. */
    @Transactional
    public TickResult setPrice(String symbol, BigDecimal price) {
        String normalized = QuoteService.normalize(symbol);
        Stock stock = stocks.findForUpdate(normalized).orElseThrow(() -> MarketException.stockNotFound(normalized));
        OffsetDateTime now = OffsetDateTime.now(clock);
        int triggered = updates.apply(stock, PriceMath.price(price), now);
        log.info("Precio controlado: {} = {} ({} alertas disparadas)", normalized, stock.getCurrentPrice(), triggered);
        return new TickResult(now, triggered, List.of(QuoteResponse.from(stock)));
    }
}
