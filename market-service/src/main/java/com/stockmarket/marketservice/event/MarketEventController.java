package com.stockmarket.marketservice.event;

import com.stockmarket.marketservice.error.MarketException;
import java.util.List;
import java.util.Locale;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Feed interno de eventos para otros servicios (Order evalúa órdenes limitadas con PRICE_UPDATED; Notification y
 * Analytics consumen PRICE_ALERT_TRIGGERED). El consumidor guarda el último {@code sequence} leído y pide los
 * siguientes con {@code after}. Debe ignorar un {@code eventId} ya procesado.
 */
@RestController
@RequestMapping(path = "/internal/v1/market/events", produces = MediaType.APPLICATION_JSON_VALUE)
public class MarketEventController {

    static final int MAX_LIMIT = 500;

    private final MarketEventStore store;

    public MarketEventController(MarketEventStore store) {
        this.store = store;
    }

    public record EventPage(List<MarketEvent> events, long nextAfter) {
    }

    @GetMapping
    public EventPage read(@RequestParam(name = "after", defaultValue = "0") long after,
                          @RequestParam(name = "limit", defaultValue = "100") int limit,
                          @RequestParam(name = "type", required = false) String type) {
        if (after < 0) {
            throw MarketException.badRequest("'after' no puede ser negativo");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw MarketException.badRequest("'limit' debe estar entre 1 y " + MAX_LIMIT);
        }
        MarketEventType eventType = null;
        if (type != null && !type.isBlank()) {
            try {
                eventType = MarketEventType.valueOf(type.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw MarketException.badRequest("'type' debe ser PRICE_UPDATED o PRICE_ALERT_TRIGGERED");
            }
        }
        List<MarketEvent> events = store.readAfter(after, limit, eventType);
        long next = events.isEmpty() ? after : events.get(events.size() - 1).sequence();
        return new EventPage(events, next);
    }
}
