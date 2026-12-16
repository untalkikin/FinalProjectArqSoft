package com.stockmarket.orderservice;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.stockmarket.orderservice.Models.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(
    properties =
        "spring.datasource.url=jdbc:h2:mem:engine-tests;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@ActiveProfiles("local")
class OrderEngineTest {
  @Autowired OrderEngine engine;
  @Autowired JdbcTemplate db;
  @MockitoSpyBean DemoTradingGateway gateway;
  static final UUID ANA = DemoTradingGateway.ANA, BRUNO = DemoTradingGateway.BRUNO;

  static BigDecimal money(String value) {
    return new BigDecimal(value);
  }

  @BeforeEach
  void resetData() {
    for (String table :
        List.of(
            "demo_movements",
            "demo_positions",
            "demo_wallets",
            "outbox",
            "processed_events",
            "quotes",
            "orders")) db.update("DELETE FROM " + table);
    gateway.seed();
  }

  CreateOrder limit(Side side, int quantity, String price) {
    return new CreateOrder(side, OrderType.LIMIT, "AAPL", quantity, money(price));
  }

  Order create(Side side, int quantity, String price) {
    return engine.create(ANA, UUID.randomUUID().toString(), limit(side, quantity, price)).order();
  }

  QuoteEvent quote(String price) {
    return new QuoteEvent(UUID.randomUUID(), "AAPL", money(price), Instant.now());
  }

  BigDecimal amount(String column) {
    return db.queryForObject(
        "SELECT " + column + " FROM demo_wallets WHERE user_id=?", BigDecimal.class, ANA);
  }

  int count(String table) {
    return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
  }

  @Test
  void pendingBuyReservesButDoesNotTrade() {
    engine.onQuote(quote("100"));
    Order order = create(Side.BUY, 2, "90");
    assertThat(order.status()).isEqualTo(Status.PENDING);
    assertThat(order.executionPrice()).isNull();
    assertThat(amount("available")).isEqualByComparingTo("9820");
    assertThat(amount("reserved")).isEqualByComparingTo("180");
    assertThat(
            db.queryForObject(
                "SELECT quantity FROM demo_positions WHERE user_id=? AND symbol='AAPL'",
                Integer.class,
                ANA))
        .isEqualTo(10);
  }

  @Test
  void executesAtLimitOnlyOnceAndUpdatesPortfolio() {
    Order order = create(Side.BUY, 2, "90");
    QuoteEvent event = quote("90");
    assertThat(engine.onQuote(event).executed()).isEqualTo(1);
    assertThat(engine.onQuote(event).duplicate()).isTrue();
    assertThat(engine.owned(order.id(), ANA).status()).isEqualTo(Status.EXECUTED);
    assertThat(amount("available")).isEqualByComparingTo("9820");
    assertThat(amount("reserved")).isZero();
    assertThat(
            db.queryForObject(
                "SELECT quantity FROM demo_positions WHERE user_id=? AND symbol='AAPL'",
                Integer.class,
                ANA))
        .isEqualTo(12);
    assertThat(
            db.queryForObject(
                "SELECT COUNT(*) FROM demo_movements WHERE operation='SETTLE'", Integer.class))
        .isEqualTo(1);
    assertThat(
            db.queryForObject(
                "SELECT COUNT(*) FROM outbox WHERE event_type='OrderExecuted'", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void betterPriceReleasesUnusedReserve() {
    Order order = create(Side.BUY, 2, "90");
    engine.onQuote(quote("85"));
    assertThat(engine.owned(order.id(), ANA).executionPrice()).isEqualByComparingTo("85");
    assertThat(amount("available")).isEqualByComparingTo("9830");
    assertThat(amount("reserved")).isZero();
  }

  @Test
  void sellWaitsUntilPriceAtOrAboveLimit() {
    Order order = create(Side.SELL, 3, "110");
    engine.onQuote(quote("109"));
    assertThat(engine.owned(order.id(), ANA).status()).isEqualTo(Status.PENDING);
    engine.onQuote(quote("110"));
    assertThat(engine.owned(order.id(), ANA).status()).isEqualTo(Status.EXECUTED);
    assertThat(amount("available")).isEqualByComparingTo("10330");
    assertThat(
            db.queryForObject(
                "SELECT quantity FROM demo_positions WHERE user_id=? AND symbol='AAPL'",
                Integer.class,
                ANA))
        .isEqualTo(7);
  }

  @Test
  void sellExecutesAtBetterPrice() {
    Order order = create(Side.SELL, 1, "110");
    engine.onQuote(quote("120"));
    assertThat(engine.owned(order.id(), ANA).executionPrice()).isEqualByComparingTo("120");
  }

  @Test
  void cancellationReleasesFundsExactlyOnce() {
    Order order = create(Side.BUY, 2, "90");
    assertThat(engine.cancel(order.id(), ANA).status()).isEqualTo(Status.CANCELLED);
    engine.cancel(order.id(), ANA);
    engine.onQuote(quote("80"));
    assertThat(amount("available")).isEqualByComparingTo("10000");
    assertThat(amount("reserved")).isZero();
    assertThat(count("demo_movements")).isEqualTo(2);
    assertThat(engine.owned(order.id(), ANA).status()).isEqualTo(Status.CANCELLED);
  }

  @Test
  void cancellationReleasesReservedShares() {
    Order order = create(Side.SELL, 5, "110");
    engine.cancel(order.id(), ANA);
    assertThat(
            db.queryForObject(
                "SELECT reserved FROM demo_positions WHERE user_id=? AND symbol='AAPL'",
                Integer.class,
                ANA))
        .isZero();
  }

  @Test
  void executedOrderCannotBeCancelled() {
    Order order = create(Side.BUY, 1, "90");
    engine.onQuote(quote("90"));
    assertThatThrownBy(() -> engine.cancel(order.id(), ANA))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("ORDER_NOT_PENDING");
  }

  @Test
  void insufficientFundsLeavesNoOrderOrReservation() {
    assertThatThrownBy(() -> create(Side.BUY, 1000, "100"))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("INSUFFICIENT_FUNDS");
    assertThat(count("orders")).isZero();
    assertThat(count("outbox")).isZero();
    assertThat(amount("available")).isEqualByComparingTo("10000");
  }

  @Test
  void preventsOversellingAndDuplicateShareReservations() {
    create(Side.SELL, 8, "100");
    assertThatThrownBy(() -> create(Side.SELL, 3, "100"))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("INSUFFICIENT_POSITION");
    assertThat(count("orders")).isEqualTo(1);
  }

  @Test
  void repeatedCreateReturnsSameOrderAndRejectsChangedPayload() {
    CreateOrder body = limit(Side.BUY, 2, "90");
    Created first = engine.create(ANA, "same-request", body);
    Created second = engine.create(ANA, "same-request", limit(Side.BUY, 2, "90.0"));
    assertThat(second.replayed()).isTrue();
    assertThat(second.order().id()).isEqualTo(first.order().id());
    assertThatThrownBy(() -> engine.create(ANA, "same-request", limit(Side.BUY, 3, "90")))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("IDEMPOTENCY_CONFLICT");
    assertThat(count("orders")).isEqualTo(1);
  }

  @Test
  void keyIsScopedByUser() {
    engine.create(ANA, "same", limit(Side.BUY, 1, "90"));
    engine.create(BRUNO, "same", limit(Side.BUY, 1, "90"));
    assertThat(count("orders")).isEqualTo(2);
  }

  @Test
  void hidesOtherUsersOrders() {
    Order order = create(Side.BUY, 1, "90");
    assertThat(engine.list(BRUNO, 50, 0)).isEmpty();
    assertThatThrownBy(() -> engine.cancel(order.id(), BRUNO))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("ORDER_NOT_FOUND");
  }

  @Test
  void marketOrderUsesFreshSimulatedPrice() {
    engine.onQuote(quote("100"));
    Order order =
        engine
            .create(ANA, "market", new CreateOrder(Side.BUY, OrderType.MARKET, "AAPL", 2, null))
            .order();
    assertThat(order.status()).isEqualTo(Status.EXECUTED);
    assertThat(order.executionPrice()).isEqualByComparingTo("100");
  }

  @Test
  void unavailableQuoteDoesNotConfirmMarketOrder() {
    assertThatThrownBy(
            () ->
                engine.create(
                    ANA, "market", new CreateOrder(Side.BUY, OrderType.MARKET, "AAPL", 2, null)))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("QUOTE_UNAVAILABLE");
    assertThat(count("orders")).isZero();
  }

  @Test
  void currentQuoteMayExecuteLimitImmediately() {
    engine.onQuote(quote("80"));
    assertThat(create(Side.BUY, 1, "90").status()).isEqualTo(Status.EXECUTED);
  }

  @Test
  void rejectsDuplicateEventIdWithChangedData() {
    QuoteEvent event = quote("100");
    engine.onQuote(event);
    assertThatThrownBy(
            () ->
                engine.onQuote(
                    new QuoteEvent(event.eventId(), "AAPL", money("80"), event.timestamp())))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("EVENT_ID_CONFLICT");
  }

  @Test
  void ignoresOutOfOrderQuoteWithoutExecuting() {
    Instant now = Instant.now();
    engine.onQuote(new QuoteEvent(UUID.randomUUID(), "AAPL", money("100"), now));
    Order order = create(Side.BUY, 1, "90");
    assertThat(
            engine
                .onQuote(
                    new QuoteEvent(UUID.randomUUID(), "AAPL", money("80"), now.minusSeconds(1)))
                .ignoredOlderQuote())
        .isTrue();
    assertThat(engine.owned(order.id(), ANA).status()).isEqualTo(Status.PENDING);
  }

  @Test
  void rejectsStaleAndFutureQuotes() {
    for (Instant time : List.of(Instant.now().minusSeconds(600), Instant.now().plusSeconds(600)))
      assertThatThrownBy(
              () -> engine.onQuote(new QuoteEvent(UUID.randomUUID(), "AAPL", money("80"), time)))
          .isInstanceOf(ApiException.class)
          .extracting("code")
          .isEqualTo("INVALID_QUOTE_TIME");
    assertThat(count("processed_events")).isZero();
  }

  @Test
  void walletFailureRollsBackCreation() {
    doThrow(
            new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE, "TRADING_DEPENDENCY_UNAVAILABLE", "mock down"))
        .when(gateway)
        .reserve(any());
    assertThatThrownBy(() -> create(Side.BUY, 1, "90")).isInstanceOf(ApiException.class);
    assertThat(count("orders")).isZero();
    assertThat(count("outbox")).isZero();
  }

  @Test
  void partialSettlementFailureRollsBackQuoteStateWalletAndOutbox() {
    Order order = create(Side.BUY, 1, "90");
    doAnswer(
            call -> {
              call.callRealMethod();
              throw new ApiException(
                  HttpStatus.SERVICE_UNAVAILABLE,
                  "TRADING_DEPENDENCY_UNAVAILABLE",
                  "mock failed after write");
            })
        .when(gateway)
        .settle(any(), any());
    QuoteEvent event = quote("80");
    assertThatThrownBy(() -> engine.onQuote(event)).isInstanceOf(ApiException.class);
    assertThat(engine.owned(order.id(), ANA).status()).isEqualTo(Status.PENDING);
    assertThat(amount("reserved")).isEqualByComparingTo("90");
    assertThat(count("processed_events")).isZero();
    assertThat(count("quotes")).isZero();
    assertThat(count("outbox")).isEqualTo(1);
  }

  @Test
  void concurrentDuplicateEventsSettleOnce() throws Exception {
    create(Side.BUY, 1, "90");
    QuoteEvent event = quote("80");
    try (var pool = Executors.newFixedThreadPool(6)) {
      var work = new ArrayList<Callable<QuoteResult>>();
      for (int i = 0; i < 6; i++) work.add(() -> engine.onQuote(event));
      int executions = 0;
      for (var result : pool.invokeAll(work)) executions += result.get().executed();
      assertThat(executions).isEqualTo(1);
    }
    assertThat(amount("reserved")).isZero();
    assertThat(amount("available")).isEqualByComparingTo("9920");
  }

  @Test
  void executionAndCancellationRaceHaveOneTerminalOutcome() throws Exception {
    Order order = create(Side.BUY, 1, "90");
    try (var pool = Executors.newFixedThreadPool(2)) {
      Future<?> cancel =
          pool.submit(
              () -> {
                try {
                  engine.cancel(order.id(), ANA);
                } catch (ApiException ex) {
                  if (!ex.code.equals("ORDER_NOT_PENDING")) throw ex;
                }
              });
      Future<?> execute = pool.submit(() -> engine.onQuote(quote("80")));
      cancel.get();
      execute.get();
    }
    Status finalStatus = engine.owned(order.id(), ANA).status();
    assertThat(finalStatus).isIn(Status.EXECUTED, Status.CANCELLED);
    assertThat(amount("reserved")).isZero();
    assertThat(amount("available"))
        .isEqualByComparingTo(finalStatus == Status.EXECUTED ? "9920" : "10000");
    assertThat(count("demo_movements")).isEqualTo(2);
  }

  @Test
  void outboxUsesStableCursorAndContainsIntegrationData() {
    create(Side.BUY, 1, "90");
    engine.onQuote(quote("80"));
    var page = engine.events(0, 1);
    assertThat(page).hasSize(1);
    long after = ((Number) page.getFirst().get("sequence")).longValue();
    var second = engine.events(after, 50);
    assertThat(second).hasSize(1);
    assertThat(second.getFirst().get("type")).isEqualTo("OrderExecuted");
    assertThat(second.getFirst().get("data").toString())
        .contains("executionPrice", "userId", "orderId");
  }
}
