package com.stockmarket.orderservice;

import static com.stockmarket.orderservice.FakeTradingGateway.ANA;
import static org.assertj.core.api.Assertions.*;

import com.stockmarket.orderservice.Models.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Saga Order ↔ Wallet/Portfolio: estados, idempotencia, compensación y recuperación ante fallos. Wallet y Portfolio
 * son el doble {@link FakeTradingGateway}; la integración HTTP real se prueba en {@code HttpTradingGatewayTest}.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FakeTradingGateway.Config.class)
class OrderSagaTest {
  @Autowired OrderSaga saga;
  @Autowired OrderEngine engine;
  @Autowired JdbcTemplate db;
  @Autowired FakeTradingGateway trading;

  static BigDecimal money(String value) {
    return new BigDecimal(value);
  }

  @BeforeEach
  void reset() {
    for (String table : List.of("outbox", "processed_events", "quotes", "orders", "consumer_cursors"))
      db.update("DELETE FROM " + table);
    trading.reset();
    quote("100"); // AAPL entra al catálogo conocido por Order
  }

  QuoteResult quote(String price) {
    return saga.onQuote(new QuoteEvent(UUID.randomUUID(), "AAPL", money(price), Instant.now()));
  }

  Order create(Side side, OrderType type, int quantity, String limit) {
    return saga.create(ANA, UUID.randomUUID().toString(), body(side, type, quantity, limit)).order();
  }

  static CreateOrder body(Side side, OrderType type, int quantity, String limit) {
    return new CreateOrder(side, type, "AAPL", quantity, limit == null ? null : money(limit));
  }

  Order buy(int quantity, String limit) {
    return create(Side.BUY, OrderType.LIMIT, quantity, limit);
  }

  List<String> events(UUID orderId) {
    return db.queryForList(
        "SELECT event_type FROM outbox WHERE payload LIKE ? ORDER BY sequence_id",
        String.class,
        "%" + orderId + "%");
  }

  void age(UUID orderId) {
    db.update("UPDATE orders SET updated_at=? WHERE id=?", OrderEngine.sqlTime(Instant.now().minusSeconds(120)), orderId);
  }

  ApiException apiError(Runnable call) {
    return catchThrowableOfType(ApiException.class, call::run);
  }

  // ------------------------------------------------------------------ flujo feliz

  @Test
  void pendingBuyReservesFundsButDoesNotTrade() {
    Order order = buy(2, "90");
    assertThat(order.status()).isEqualTo(Status.PENDING);
    assertThat(order.executionPrice()).isNull();
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("9820");
    assertThat(trading.reservedMoney()).isEqualByComparingTo("180");
    assertThat(trading.count("settle")).isZero();
    assertThat(events(order.id())).containsExactly("OrderPending");
  }

  @Test
  void quoteAtOrBelowLimitExecutesChargesAndAddsShares() {
    Order order = buy(2, "90");
    assertThat(quote("95").executed()).isZero();

    assertThat(quote("85").executed()).isEqualTo(1);
    Order executed = engine.get(order.id());
    assertThat(executed.status()).isEqualTo(Status.EXECUTED);
    assertThat(executed.executionPrice()).isEqualByComparingTo("85");
    // Reservó 180, cobró 2 × 85 = 170 y devolvió 10.
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("9830");
    assertThat(trading.shares.get(FakeTradingGateway.key(ANA, "AAPL"))).isEqualTo(12);
    assertThat(events(order.id())).containsExactly("OrderPending", "OrderExecuted");
  }

  @Test
  void duplicateQuoteEventDoesNotSettleTwice() {
    Order order = buy(2, "90");
    QuoteEvent event = new QuoteEvent(UUID.randomUUID(), "AAPL", money("80"), Instant.now());
    assertThat(saga.onQuote(event).executed()).isEqualTo(1);
    assertThat(saga.onQuote(event).duplicate()).isTrue();
    assertThat(trading.count("settle")).isEqualTo(1);
    assertThat(events(order.id())).containsExactly("OrderPending", "OrderExecuted");
  }

  @Test
  void favorableQuoteAtCreationExecutesImmediately() {
    Order order = buy(1, "120");
    assertThat(order.status()).isEqualTo(Status.EXECUTED);
    assertThat(order.executionPrice()).isEqualByComparingTo("100");
  }

  @Test
  void marketOrderExecutesAtTheQuotedPrice() {
    Order order = create(Side.BUY, OrderType.MARKET, 3, null);
    assertThat(order.status()).isEqualTo(Status.EXECUTED);
    assertThat(order.executionPrice()).isEqualByComparingTo("100");
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("9700");
    assertThat(events(order.id())).containsExactly("OrderExecuted");
  }

  @Test
  void marketOrderWithoutFreshQuoteCreatesNothing() {
    db.update("UPDATE quotes SET quoted_at=?", OrderEngine.sqlTime(Instant.now().minusSeconds(3600)));
    ApiException error = apiError(() -> create(Side.BUY, OrderType.MARKET, 1, null));
    assertThat(error.status).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(error.code).isEqualTo("QUOTE_UNAVAILABLE");
    assertThat(db.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isZero();
    assertThat(trading.calls).isEmpty();
  }

  @Test
  void symbolOutsideMarketCatalogIsRejected() {
    ApiException error =
        apiError(
            () ->
                saga.create(
                    ANA,
                    "k-unknown",
                    new CreateOrder(Side.BUY, OrderType.LIMIT, "ZZZZ", 1, money("10"))));
    assertThat(error.code).isEqualTo("UNKNOWN_SYMBOL");
  }

  @Test
  void sellReservesSharesAndExecutesAtOrAboveLimit() {
    Order order = create(Side.SELL, OrderType.LIMIT, 4, "110");
    assertThat(order.status()).isEqualTo(Status.PENDING);
    assertThat(trading.reservedShares()).isEqualTo(4);

    quote("112");
    assertThat(engine.get(order.id()).status()).isEqualTo(Status.EXECUTED);
    assertThat(trading.shares.get(FakeTradingGateway.key(ANA, "AAPL"))).isEqualTo(6);
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("10448"); // 10000 + 4 × 112
  }

  @Test
  void twoPendingSellsCannotSellTheSameSharesTwice() {
    create(Side.SELL, OrderType.LIMIT, 7, "150");
    ApiException error = apiError(() -> create(Side.SELL, OrderType.LIMIT, 4, "150"));
    assertThat(error.code).isEqualTo("INSUFFICIENT_POSITION");
  }

  // ------------------------------------------------------------------ idempotencia y rechazos

  @Test
  void sameIdempotencyKeyReturnsTheSameOrderWithoutReservingTwice() {
    CreateOrder body = body(Side.BUY, OrderType.LIMIT, 2, "90");
    Created first = saga.create(ANA, "k-1", body);
    Created again = saga.create(ANA, "k-1", body);
    assertThat(again.replayed()).isTrue();
    assertThat(again.order().id()).isEqualTo(first.order().id());
    assertThat(trading.count("reserve")).isEqualTo(1);

    ApiException conflict =
        apiError(() -> saga.create(ANA, "k-1", body(Side.BUY, OrderType.LIMIT, 3, "90")));
    assertThat(conflict.code).isEqualTo("IDEMPOTENCY_CONFLICT");
  }

  @Test
  void insufficientFundsRejectsAndTheReplayRepeatsTheSameAnswer() {
    CreateOrder body = body(Side.BUY, OrderType.LIMIT, 1000, "90"); // 90 000 > 10 000
    ApiException first = apiError(() -> saga.create(ANA, "k-poor", body));
    assertThat(first.status).isEqualTo(HttpStatus.CONFLICT);
    assertThat(first.code).isEqualTo("INSUFFICIENT_FUNDS");

    ApiException replay = apiError(() -> saga.create(ANA, "k-poor", body));
    assertThat(replay.code).isEqualTo("INSUFFICIENT_FUNDS");
    assertThat(trading.count("reserve")).isEqualTo(1);
    Order rejected = engine.list(ANA, 10, 0).getFirst();
    assertThat(rejected.status()).isEqualTo(Status.REJECTED);
    assertThat(events(rejected.id())).containsExactly("OrderRejected");
  }

  @Test
  void concurrentRequestsWithTheSameKeyCreateOneOrder() throws Exception {
    CreateOrder body = body(Side.BUY, OrderType.LIMIT, 2, "90");
    int parallel = 8;
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(parallel);
    try {
      List<Future<UUID>> results = new ArrayList<>();
      for (int i = 0; i < parallel; i++)
        results.add(
            pool.submit(
                () -> {
                  start.await();
                  return saga.create(ANA, "k-race", body).order().id();
                }));
      start.countDown();
      Set<UUID> ids = new HashSet<>();
      for (Future<UUID> f : results) ids.add(f.get());
      assertThat(ids).hasSize(1);
      assertThat(trading.reservedMoney()).isEqualByComparingTo("180");
      assertThat(engine.get(ids.iterator().next()).status()).isEqualTo(Status.PENDING);
    } finally {
      pool.shutdownNow();
    }
  }

  // ------------------------------------------------------------------ cancelar

  @Test
  void cancelReleasesTheReservationOnce() {
    Order order = buy(2, "80");
    Order cancelled = saga.cancel(order.id(), ANA);
    assertThat(cancelled.status()).isEqualTo(Status.CANCELLED);
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("10000");

    assertThat(saga.cancel(order.id(), ANA).status()).isEqualTo(Status.CANCELLED);
    assertThat(trading.count("release")).isEqualTo(1);
    assertThat(events(order.id())).containsExactly("OrderPending", "OrderCancelled");

    // Una cotización favorable posterior no ejecuta una orden cancelada.
    assertThat(quote("70").executed()).isZero();
  }

  @Test
  void executedOrderCannotBeCancelled() {
    Order order = buy(1, "120"); // se ejecuta de inmediato
    ApiException error = apiError(() -> saga.cancel(order.id(), ANA));
    assertThat(error.code).isEqualTo("ORDER_NOT_PENDING");
  }

  @Test
  void anotherUsersOrderIsNotFound() {
    Order order = buy(1, "50");
    ApiException error = apiError(() -> saga.cancel(order.id(), FakeTradingGateway.BRUNO));
    assertThat(error.status).isEqualTo(HttpStatus.NOT_FOUND);
  }

  // ------------------------------------------------------------------ fallos y recuperación

  @Test
  void walletDownKeepsTheOrderReservingAndTheClientRetryCompletesIt() {
    CreateOrder body = body(Side.BUY, OrderType.LIMIT, 2, "90");
    trading.failNext("reserve");
    ApiException error = apiError(() -> saga.create(ANA, "k-retry", body));
    assertThat(error.status).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(error.code).isEqualTo("TRADING_DEPENDENCY_UNAVAILABLE");
    Order reserving = engine.list(ANA, 10, 0).getFirst();
    assertThat(reserving.status()).isEqualTo(Status.RESERVING);

    // El cliente reintenta con la misma clave cuando Wallet vuelve: misma orden, ahora PENDING.
    Created retried = saga.create(ANA, "k-retry", body);
    assertThat(retried.order().id()).isEqualTo(reserving.id());
    assertThat(retried.order().status()).isEqualTo(Status.PENDING);
    assertThat(trading.reservedMoney()).isEqualByComparingTo("180");
  }

  @Test
  void recoveryAbortsAReservationThatNeverGotConfirmed() {
    CreateOrder body = body(Side.BUY, OrderType.LIMIT, 2, "90");
    trading.failNext("reserve");
    apiError(() -> saga.create(ANA, "k-abort", body));
    Order reserving = engine.list(ANA, 10, 0).getFirst();
    age(reserving.id());

    saga.recover();

    Order aborted = engine.get(reserving.id());
    assertThat(aborted.status()).isEqualTo(Status.REJECTED);
    assertThat(aborted.rejectionCode()).isEqualTo("RESERVATION_ABORTED");
    assertThat(trading.count("release")).isEqualTo(1);
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("10000");
    // La clave ya tiene un resultado: el reintento lo repite.
    assertThat(apiError(() -> saga.create(ANA, "k-abort", body)).code).isEqualTo("RESERVATION_ABORTED");
  }

  @Test
  void settlementFailureIsRetriedUntilTheOrderIsExecuted() {
    Order order = buy(2, "90");
    trading.failNext("settle");
    quote("85");
    Order executing = engine.get(order.id());
    assertThat(executing.status()).isEqualTo(Status.EXECUTING);
    assertThat(executing.executionPrice()).isEqualByComparingTo("85");
    assertThat(events(order.id())).containsExactly("OrderPending");

    age(order.id());
    saga.recover();

    assertThat(engine.get(order.id()).status()).isEqualTo(Status.EXECUTED);
    assertThat(events(order.id())).containsExactly("OrderPending", "OrderExecuted");
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("9830");
  }

  @Test
  void cancellationWhileWalletIsDownCompletesLater() {
    Order order = buy(2, "80");
    trading.failNext("release");
    ApiException error = apiError(() -> saga.cancel(order.id(), ANA));
    assertThat(error.code).isEqualTo("CANCELLATION_PENDING");
    assertThat(engine.get(order.id()).status()).isEqualTo(Status.CANCELLING);
    // Mientras se cancela no se ejecuta.
    assertThat(quote("70").executed()).isZero();

    age(order.id());
    saga.recover();
    assertThat(engine.get(order.id()).status()).isEqualTo(Status.CANCELLED);
    assertThat(trading.available.get(ANA)).isEqualByComparingTo("10000");
  }

  @Test
  void staleOrFutureQuotesAreRejectedWithoutExecuting() {
    buy(2, "90");
    ApiException stale =
        apiError(
            () ->
                saga.onQuote(
                    new QuoteEvent(
                        UUID.randomUUID(), "AAPL", money("50"), Instant.now().minusSeconds(3600))));
    assertThat(stale.code).isEqualTo("INVALID_QUOTE_TIME");
    assertThat(trading.count("settle")).isZero();
  }
}
