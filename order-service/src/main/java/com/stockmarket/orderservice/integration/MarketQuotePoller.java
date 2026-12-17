package com.stockmarket.orderservice.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.stockmarket.orderservice.ApiException;
import com.stockmarket.orderservice.Models.QuoteEvent;
import com.stockmarket.orderservice.OrderSaga;
import com.stockmarket.orderservice.logging.HttpLoggingFilter;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Integración Market → Order: lee el feed interno de Market ({@code GET /internal/v1/market/events?type=PRICE_UPDATED},
 * scope {@code market:events:read}) y entrega cada cotización a {@link OrderSaga#onQuote}, que ejecuta las órdenes
 * limitadas cuyo precio se alcanzó.
 *
 * <p>Entrega "al menos una vez": el cursor ({@code sequence}) se guarda después de procesar cada evento; si Order se
 * cae a la mitad, relee y {@code onQuote} descarta el {@code eventId} repetido. Las cotizaciones más viejas que
 * {@code QUOTE_MAX_AGE_SECONDS} se saltan (al arrancar por primera vez no se re-ejecuta el historial).
 */
@Component
public class MarketQuotePoller {
  static final String SOURCE = "market:PRICE_UPDATED";
  private static final int MAX_PAGES_PER_TICK = 20;
  private static final Logger log = LoggerFactory.getLogger(MarketQuotePoller.class);

  private final RestClient market;
  private final ServiceTokenProvider tokens;
  private final ConsumerCursors cursors;
  private final OrderSaga saga;
  private final Clock clock;
  private final boolean enabled;
  private final int batchSize;
  private final long maxAgeSeconds;

  public MarketQuotePoller(
      IntegrationProperties props,
      RestClient.Builder builder,
      ServiceTokenProvider tokens,
      ConsumerCursors cursors,
      OrderSaga saga,
      Clock clock,
      @Value("${app.quotes.max-age-seconds:300}") long maxAgeSeconds) {
    this.market = HttpClients.create(builder, props.market().baseUrl(), props.timeoutMs(), "market");
    this.tokens = tokens;
    this.cursors = cursors;
    this.saga = saga;
    this.clock = clock;
    this.enabled = props.market().pollEnabled();
    this.batchSize = props.market().batchSize();
    this.maxAgeSeconds = maxAgeSeconds;
  }

  @Scheduled(
      fixedDelayString = "${app.integration.market.poll-interval-ms:2000}",
      initialDelayString = "${app.integration.market.poll-initial-delay-ms:3000}")
  public void scheduledPoll() {
    if (!enabled) return;
    MDC.put(HttpLoggingFilter.MDC_KEY, "poll-" + HttpLoggingFilter.newCorrelationId());
    try {
      int processed = pollOnce();
      if (processed > 0) log.info("Market → Order: {} cotizaciones procesadas", processed);
    } catch (RuntimeException e) {
      log.warn("No se pudo leer el feed de Market (se reintenta): {}", e.getMessage());
    } finally {
      MDC.remove(HttpLoggingFilter.MDC_KEY);
    }
  }

  /** Lee y procesa los eventos nuevos. Devuelve cuántas cotizaciones se entregaron a la saga. */
  public int pollOnce() {
    int processed = 0;
    long cursor = cursors.get(SOURCE);
    for (int page = 0; page < MAX_PAGES_PER_TICK; page++) {
      JsonNode events = fetch(cursor).path("events");
      for (JsonNode event : events) {
        if (handle(event)) processed++;
        cursor = event.get("sequence").asLong();
        cursors.save(SOURCE, cursor);
      }
      if (events.size() < batchSize) break;
    }
    return processed;
  }

  private JsonNode fetch(long after) {
    try {
      return market
          .get()
          .uri(
              "/internal/v1/market/events?after={after}&limit={limit}&type=PRICE_UPDATED",
              after,
              batchSize)
          .headers(h -> h.setBearerAuth(tokens.token()))
          .retrieve()
          .body(JsonNode.class);
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().value() == 401) tokens.invalidate();
      throw e;
    }
  }

  private boolean handle(JsonNode event) {
    JsonNode data = event.path("data");
    Instant at = OffsetDateTime.parse(event.get("occurredAt").asText()).toInstant();
    if (at.isBefore(clock.instant().minusSeconds(maxAgeSeconds))) return false;
    QuoteEvent quote =
        new QuoteEvent(
            UUID.fromString(event.get("eventId").asText()),
            data.get("symbol").asText(),
            new BigDecimal(data.get("currentPrice").asText()),
            at);
    try {
      var result = saga.onQuote(quote);
      if (result.executed() > 0)
        log.info(
            "Cotización {} {} disparó {} orden(es)",
            quote.symbol(),
            quote.currentPrice(),
            result.executed());
      return true;
    } catch (ApiException e) {
      // Cotización inválida para Order (caducada, eventId con otros datos): se descarta sin bloquear el feed.
      log.warn("Cotización {} descartada: {}", quote.eventId(), e.getMessage());
      return false;
    }
  }
}
