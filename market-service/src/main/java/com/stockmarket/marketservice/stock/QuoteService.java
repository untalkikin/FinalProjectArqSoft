package com.stockmarket.marketservice.stock;

import com.stockmarket.marketservice.error.MarketException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QuoteService {

    /** Límite de símbolos por consulta múltiple. */
    static final int MAX_SYMBOLS = 50;

    private final StockRepository stocks;

    public QuoteService(StockRepository stocks) {
        this.stocks = stocks;
    }

    public static String normalize(String symbol) {
        return symbol == null ? "" : symbol.trim().toUpperCase(Locale.ROOT);
    }

    @Transactional(readOnly = true)
    public List<StockResponse> catalog() {
        return stocks.findAllByOrderBySymbolAsc().stream().map(StockResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public QuoteResponse quote(String symbol) {
        String normalized = normalize(symbol);
        return stocks.findById(normalized).map(QuoteResponse::from)
                .orElseThrow(() -> MarketException.stockNotFound(normalized));
    }

    /** Todas las cotizaciones, o solo las de {@code symbols} (separados por comas). Un símbolo inexistente da 404. */
    @Transactional(readOnly = true)
    public List<QuoteResponse> quotes(String symbols) {
        if (symbols == null || symbols.isBlank()) {
            return stocks.findAllByOrderBySymbolAsc().stream().map(QuoteResponse::from).toList();
        }
        Set<String> requested = new LinkedHashSet<>();
        for (String s : symbols.split(",")) {
            String normalized = normalize(s);
            if (!normalized.isEmpty()) {
                requested.add(normalized);
            }
        }
        if (requested.isEmpty() || requested.size() > MAX_SYMBOLS) {
            throw MarketException.badRequest("Indique entre 1 y " + MAX_SYMBOLS + " símbolos separados por comas");
        }
        List<Stock> found = stocks.findBySymbolInOrderBySymbolAsc(requested);
        if (found.size() != requested.size()) {
            Set<String> missing = new LinkedHashSet<>(requested);
            found.forEach(s -> missing.remove(s.getSymbol()));
            throw MarketException.stockNotFound(String.join(",", missing));
        }
        return found.stream().map(QuoteResponse::from).toList();
    }
}
