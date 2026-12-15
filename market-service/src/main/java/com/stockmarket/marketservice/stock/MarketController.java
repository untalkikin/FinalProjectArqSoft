package com.stockmarket.marketservice.stock;

import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Catálogo y cotizaciones. Requiere cualquier JWT válido (usuario o servicio). */
@RestController
@RequestMapping(path = "/api/v1/market", produces = MediaType.APPLICATION_JSON_VALUE)
public class MarketController {

    private final QuoteService service;

    public MarketController(QuoteService service) {
        this.service = service;
    }

    @GetMapping("/stocks")
    public List<StockResponse> catalog() {
        return service.catalog();
    }

    @GetMapping("/quotes")
    public List<QuoteResponse> quotes(@RequestParam(name = "symbols", required = false) String symbols) {
        return service.quotes(symbols);
    }

    @GetMapping("/quotes/{symbol}")
    public QuoteResponse quote(@PathVariable("symbol") String symbol) {
        return service.quote(symbol);
    }
}
