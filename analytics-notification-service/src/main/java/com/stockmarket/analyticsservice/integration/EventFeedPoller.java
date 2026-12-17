package com.stockmarket.analyticsservice.integration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.analyticsservice.events.EventAck;
import com.stockmarket.analyticsservice.events.EventEnvelope;
import com.stockmarket.analyticsservice.events.EventProcessingService;
import com.stockmarket.analyticsservice.events.EventType;
import com.stockmarket.analyticsservice.events.EventValidationException;
import com.stockmarket.analyticsservice.logging.HttpLoggingFilter;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Integración Order/Market → Analytics por consulta. Cada feed tiene su cursor ({@code consumer_cursors}); cada evento
 * pasa por {@link EventProcessingService#process}, que deduplica por {@code eventId} en la misma transacción que su
 * efecto. Entrega "al menos una vez": el cursor se guarda después de procesar cada evento.
 *
 * <table>
 *   <tr><th>Feed</th><th>Evento de origen</th><th>Evento de Analytics</th></tr>
 *   <tr><td>Order {@code GET /internal/v1/events}</td><td>{@code type=OrderExecuted}, {@code data}, {@code timestamp}</td>
 *       <td>{@code ORDER_EXECUTED}, {@code payload}, {@code occurredAt}</td></tr>
 *   <tr><td>Market {@code GET /internal/v1/market/events?type=PRICE_ALERT_TRIGGERED}</td>
 *       <td>{@code eventType}, {@code data}, {@code occurredAt}</td><td>{@code PRICE_ALERT_TRIGGERED}</td></tr>
 * </table>
 *
 * Los demás tipos de Order (Pending, Cancelled, Rejected) no cuentan en el resumen: se saltan y el cursor avanza.
 * Un evento que no cumple el contrato se registra como aviso y se salta (no bloquea el feed); un fallo de la base de
 * datos detiene la ronda sin avanzar el cursor y se reintenta en la siguiente.
 */
@Component
public class EventFeedPoller {

    public static final String ORDER_SOURCE = "order:events";
    public static final String MARKET_SOURCE = "market:PRICE_ALERT_TRIGGERED";
    private static final int MAX_PAGES_PER_TICK = 20;
    private static final Logger log = LoggerFactory.getLogger(EventFeedPoller.class);

    /** Un feed: de dónde se lee y cómo se traduce cada elemento al sobre de Analytics. */
    private record Feed(String source, RestClient client, String uri, Mapper mapper) {
    }

    @FunctionalInterface
    private interface Mapper {
        Optional<EventEnvelope> map(JsonNode event);
    }

    private final List<Feed> feeds = new ArrayList<>();
    private final ServiceTokenProvider tokens;
    private final ConsumerCursors cursors;
    private final EventProcessingService processing;
    private final ObjectMapper mapper;
    private final boolean enabled;
    private final int batchSize;

    public EventFeedPoller(IntegrationProperties props, RestClient.Builder builder, ServiceTokenProvider tokens,
                           ConsumerCursors cursors, EventProcessingService processing, ObjectMapper mapper) {
        this.tokens = tokens;
        this.cursors = cursors;
        this.processing = processing;
        this.mapper = mapper;
        this.enabled = props.pollEnabled();
        this.batchSize = props.batchSize();
        if (props.order().configured()) {
            feeds.add(new Feed(ORDER_SOURCE,
                    HttpClients.create(builder, props.order().baseUrl(), props.timeoutMs(), "order"),
                    "/internal/v1/events?after={after}&limit={limit}", this::fromOrder));
        } else {
            log.warn("ORDER_URL no configurada: Analytics no leerá las órdenes ejecutadas de Order");
        }
        if (props.market().configured()) {
            feeds.add(new Feed(MARKET_SOURCE,
                    HttpClients.create(builder, props.market().baseUrl(), props.timeoutMs(), "market"),
                    "/internal/v1/market/events?after={after}&limit={limit}&type=PRICE_ALERT_TRIGGERED",
                    this::fromMarket));
        } else {
            log.warn("MARKET_URL no configurada: Analytics no leerá las alertas de precio de Market");
        }
    }

    @Scheduled(fixedDelayString = "${app.integration.poll-interval-ms:3000}",
            initialDelayString = "${app.integration.poll-initial-delay-ms:5000}")
    public void scheduledPoll() {
        if (!enabled) {
            return;
        }
        for (Feed feed : feeds) {
            MDC.put(HttpLoggingFilter.MDC_KEY, "poll-" + HttpLoggingFilter.newCorrelationId());
            try {
                int processed = poll(feed);
                if (processed > 0) {
                    log.info("{} → Analytics: {} evento(s) procesados", feed.source(), processed);
                }
            } catch (RuntimeException e) {
                log.warn("No se pudo leer {} (se reintenta): {}", feed.source(), e.getMessage());
            } finally {
                MDC.remove(HttpLoggingFilter.MDC_KEY);
            }
        }
    }

    /** Lee una vez todos los feeds configurados. Devuelve cuántos eventos se entregaron al procesamiento. */
    public int pollOnce() {
        int processed = 0;
        for (Feed feed : feeds) {
            processed += poll(feed);
        }
        return processed;
    }

    private int poll(Feed feed) {
        int processed = 0;
        long cursor = cursors.get(feed.source());
        for (int page = 0; page < MAX_PAGES_PER_TICK; page++) {
            JsonNode events = fetch(feed, cursor);
            for (JsonNode event : events) {
                if (handle(feed, event)) {
                    processed++;
                }
                cursor = event.get("sequence").asLong();
                cursors.save(feed.source(), cursor);
            }
            if (events.size() < batchSize) {
                break;
            }
        }
        return processed;
    }

    private JsonNode fetch(Feed feed, long after) {
        try {
            JsonNode body = feed.client().get()
                    .uri(feed.uri(), after, batchSize)
                    .headers(h -> h.setBearerAuth(tokens.token()))
                    .retrieve()
                    .body(JsonNode.class);
            // Order devuelve una lista; Market, {events:[…], nextAfter}.
            return body == null ? mapper.createArrayNode() : body.isArray() ? body : body.path("events");
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 401) {
                tokens.invalidate();
            }
            throw e;
        }
    }

    private boolean handle(Feed feed, JsonNode event) {
        Optional<EventEnvelope> envelope;
        try {
            envelope = feed.mapper().map(event);
        } catch (RuntimeException e) {
            log.warn("Evento {} de {} con formato inesperado, se salta: {}", event.path("eventId").asText(),
                    feed.source(), e.getMessage());
            return false;
        }
        if (envelope.isEmpty()) {
            return false;
        }
        try {
            EventAck ack = processing.process(envelope.get());
            log.debug("Evento {} → {}", ack.eventId(), ack.outcome());
            return true;
        } catch (EventValidationException e) {
            log.warn("Evento {} de {} no cumple el contrato, se salta: {}", envelope.get().eventId(),
                    feed.source(), e.getMessage());
            return false;
        }
    }

    private Optional<EventEnvelope> fromOrder(JsonNode event) {
        if (!"OrderExecuted".equals(event.path("type").asText())) {
            return Optional.empty();
        }
        return Optional.of(new EventEnvelope(event.get("eventId").asText(), EventType.ORDER_EXECUTED.name(),
                instant(event.get("timestamp")), payload(event.get("data"))));
    }

    private Optional<EventEnvelope> fromMarket(JsonNode event) {
        if (!EventType.PRICE_ALERT_TRIGGERED.name().equals(event.path("eventType").asText())) {
            return Optional.empty();
        }
        return Optional.of(new EventEnvelope(event.get("eventId").asText(), EventType.PRICE_ALERT_TRIGGERED.name(),
                instant(event.get("occurredAt")), payload(event.get("data"))));
    }

    private static Instant instant(JsonNode value) {
        return OffsetDateTime.parse(value.asText()).toInstant();
    }

    private Map<String, Object> payload(JsonNode data) {
        return mapper.convertValue(data, new TypeReference<Map<String, Object>>() { });
    }
}
