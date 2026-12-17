package com.stockmarket.orderservice.integration;

import static com.stockmarket.orderservice.FakeTradingGateway.ANA;
import static org.assertj.core.api.Assertions.assertThat;

import com.stockmarket.orderservice.FakeTradingGateway;
import com.stockmarket.orderservice.Models.CreateOrder;
import com.stockmarket.orderservice.Models.Order;
import com.stockmarket.orderservice.Models.OrderType;
import com.stockmarket.orderservice.Models.QuoteEvent;
import com.stockmarket.orderservice.Models.Side;
import com.stockmarket.orderservice.Models.Status;
import com.stockmarket.orderservice.OrderEngine;
import com.stockmarket.orderservice.OrderSaga;
import com.stockmarket.orderservice.integration.StubServer.Reply;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Integración Market → Order por consulta: Order lee {@code GET /internal/v1/market/events} (servidor simulado con el
 * contrato de Market), guarda el cursor y ejecuta las órdenes limitadas alcanzadas.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FakeTradingGateway.Config.class)
class MarketQuotePollerTest {
  static final String FEED = "/internal/v1/market/events";
  static final StubServer stub = new StubServer();
  /** Eventos publicados por el "Market" simulado. */
  static final List<String> feed = new CopyOnWriteArrayList<>();

  @DynamicPropertySource
  static void urls(DynamicPropertyRegistry registry) {
    registry.add("app.integration.auth.base-url", stub::url);
    registry.add("app.integration.market.base-url", stub::url);
    registry.add("app.integration.market.batch-size", () -> "2");
  }

  @AfterAll
  static void stop() {
    stub.close();
  }

  @Autowired MarketQuotePoller poller;
  @Autowired ConsumerCursors cursors;
  @Autowired OrderSaga saga;
  @Autowired OrderEngine engine;
  @Autowired JdbcTemplate db;
  @Autowired FakeTradingGateway trading;

  @BeforeEach
  void setup() {
    for (String table : List.of("outbox", "processed_events", "quotes", "orders", "consumer_cursors"))
      db.update("DELETE FROM " + table);
    trading.reset();
    feed.clear();
    stub.reset();
    stub.on(
        "POST",
        "/api/v1/auth/service-token",
        r ->
            Reply.json(
                200,
                "{\"access_token\":\"tok\",\"token_type\":\"Bearer\",\"expires_in\":900,\"scope\":\"market:events:read\"}"));
    // Como Market: eventos con sequence > after, hasta limit.
    stub.on(
        "GET",
        FEED,
        r -> {
          long after = Long.parseLong(param(r.query(), "after"));
          int limit = Integer.parseInt(param(r.query(), "limit"));
          var page =
              feed.stream()
                  .filter(e -> sequenceOf(e) > after)
                  .limit(limit)
                  .collect(Collectors.joining(","));
          return Reply.json(200, "{\"events\":[" + page + "],\"nextAfter\":" + after + "}");
        });
    saga.onQuote(new QuoteEvent(UUID.randomUUID(), "AAPL", new BigDecimal("100"), Instant.now()));
  }

  static String param(String query, String name) {
    Matcher m = Pattern.compile("(?:^|&)" + name + "=([^&]*)").matcher(query);
    return m.find() ? m.group(1) : null;
  }

  static long sequenceOf(String event) {
    Matcher m = Pattern.compile("\"sequence\":(\\d+)").matcher(event);
    m.find();
    return Long.parseLong(m.group(1));
  }

  static void publish(long sequence, String price, Instant at) {
    feed.add(
        """
        {"sequence":%d,"eventId":"%s","eventType":"PRICE_UPDATED","occurredAt":"%s",
         "data":{"symbol":"AAPL","currentPrice":%s,"previousPrice":100.00,"timestamp":"%s"}}
        """
            .formatted(sequence, UUID.randomUUID(), at, price, at));
  }

  Order buyLimit(String limit) {
    return saga.create(
            ANA,
            UUID.randomUUID().toString(),
            new CreateOrder(Side.BUY, OrderType.LIMIT, "AAPL", 2, new BigDecimal(limit)))
        .order();
  }

  @Test
  void aPriceFromMarketExecutesTheLimitOrder() {
    Order order = buyLimit("90");
    Instant now = Instant.now();
    publish(1, "95.00", now.plusMillis(1)); // tiempos crecientes: dos Instant.now() pueden caer en el mismo µs
    publish(2, "88.50", now.plusMillis(2));

    assertThat(poller.pollOnce()).isEqualTo(2);

    Order executed = engine.get(order.id());
    assertThat(executed.status()).isEqualTo(Status.EXECUTED);
    assertThat(executed.executionPrice()).isEqualByComparingTo("88.50");
    assertThat(cursors.get(MarketQuotePoller.SOURCE)).isEqualTo(2);
    var first = stub.to(FEED).get(0);
    assertThat(first.authorization()).isEqualTo("Bearer tok");
    assertThat(param(first.query(), "after")).isEqualTo("0");
    assertThat(param(first.query(), "type")).isEqualTo("PRICE_UPDATED");
  }

  @Test
  void theCursorResumesWhereItLeftOffAndPagesAreFollowed() {
    Instant now = Instant.now();
    for (int i = 1; i <= 5; i++) publish(i, "99.00", now.plusMillis(i));
    assertThat(poller.pollOnce()).isEqualTo(5); // batch-size 2: páginas after=0,2,4
    assertThat(stub.to(FEED))
        .extracting(r -> param(r.query(), "after"))
        .containsExactly("0", "2", "4");

    stub.requests.clear();
    publish(6, "98.00", now.plusMillis(6));
    assertThat(poller.pollOnce()).isEqualTo(1);
    assertThat(param(stub.to(FEED).get(0).query(), "after")).isEqualTo("5");
    assertThat(cursors.get(MarketQuotePoller.SOURCE)).isEqualTo(6);
  }

  @Test
  void staleQuotesAreSkippedButTheCursorAdvances() {
    Order order = buyLimit("90");
    publish(1, "80.00", Instant.now().minusSeconds(3600));

    assertThat(poller.pollOnce()).isZero();

    assertThat(engine.get(order.id()).status()).isEqualTo(Status.PENDING);
    assertThat(cursors.get(MarketQuotePoller.SOURCE)).isEqualTo(1);
  }

  @Test
  void aRedeliveredEventDoesNotExecuteTwice() {
    Order order = buyLimit("90");
    publish(1, "85.00", Instant.now().plusMillis(1));
    poller.pollOnce();
    cursors.save(MarketQuotePoller.SOURCE, 0); // como si Order se hubiera caído antes de guardar el cursor
    poller.pollOnce();

    assertThat(engine.get(order.id()).status()).isEqualTo(Status.EXECUTED);
    assertThat(trading.count("settle")).isEqualTo(1);
  }
}
