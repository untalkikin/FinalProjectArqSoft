package com.stockmarket.orderservice.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.orderservice.Models.Order;
import com.stockmarket.orderservice.Models.OrderType;
import com.stockmarket.orderservice.Models.Side;
import com.stockmarket.orderservice.Models.Status;
import com.stockmarket.orderservice.TradingGateway.Rejected;
import com.stockmarket.orderservice.TradingGateway.Unavailable;
import com.stockmarket.orderservice.integration.StubServer.Reply;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

/** Contratos HTTP de Order con User (token), Wallet y Portfolio, contra un servidor simulado real. */
class HttpTradingGatewayTest {
  static final UUID ANA = UUID.fromString("11111111-1111-4111-8111-111111111111");
  static final String TOKEN = "/api/v1/auth/service-token";
  static final String WALLET = "/internal/v1/wallet/order-updates";
  static final String RESERVATIONS = "/internal/v1/portfolio/reservations";
  static final String EXECUTIONS = "/internal/v1/portfolio/executions";

  final ObjectMapper mapper = new ObjectMapper();
  final AtomicInteger issued = new AtomicInteger();
  StubServer stub;
  HttpTradingGateway gateway;

  @BeforeEach
  void setup() {
    stub = new StubServer();
    stub.on(
        "POST",
        TOKEN,
        r ->
            Reply.json(
                200,
                "{\"access_token\":\"tok-%d\",\"token_type\":\"Bearer\",\"expires_in\":900,\"scope\":\"wallet:write portfolio:write\"}"
                    .formatted(issued.incrementAndGet())));
    gateway = gatewayAt(stub.url());
  }

  @AfterEach
  void close() {
    stub.close();
    MDC.clear();
  }

  HttpTradingGateway gatewayAt(String businessUrl) {
    var props =
        new IntegrationProperties(
            1000,
            new IntegrationProperties.Auth(stub.url(), "order-service", "test-order-service-secret"),
            new IntegrationProperties.Endpoint(businessUrl),
            new IntegrationProperties.Endpoint(businessUrl),
            new IntegrationProperties.Market(stub.url(), false, 200));
    var tokens = new ServiceTokenProvider(props, RestClient.builder(), Clock.systemUTC());
    return new HttpTradingGateway(props, RestClient.builder(), tokens, mapper);
  }

  static Order order(Side side, String reservedAmount) {
    Instant now = Instant.now();
    return new Order(
        UUID.randomUUID(),
        ANA,
        side,
        OrderType.LIMIT,
        "AAPL",
        2,
        new BigDecimal("90.00"),
        reservedAmount == null ? null : new BigDecimal(reservedAmount),
        Status.PENDING,
        null,
        null,
        null,
        now,
        now);
  }

  JsonNode json(String body) throws Exception {
    return mapper.readTree(body);
  }

  @Test
  void buyReserveSendsWalletPendingWithServiceTokenAndCorrelationId() throws Exception {
    stub.on("POST", WALLET, r -> Reply.json(201, "{}"));
    MDC.put("cid", "abc123");
    Order order = order(Side.BUY, "180.001");

    gateway.reserve(order);

    JsonNode credentials = json(stub.to(TOKEN).get(0).body());
    assertThat(credentials.get("clientId").asText()).isEqualTo("order-service");
    assertThat(credentials.get("clientSecret").asText()).isEqualTo("test-order-service-secret");
    var call = stub.to(WALLET).get(0);
    assertThat(call.authorization()).isEqualTo("Bearer tok-1");
    assertThat(call.correlationId()).isEqualTo("abc123");
    JsonNode body = json(call.body());
    assertThat(body.get("orderId").asText()).isEqualTo(order.id().toString());
    assertThat(body.get("userId").asText()).isEqualTo(ANA.toString());
    assertThat(body.get("side").asText()).isEqualTo("BUY");
    assertThat(body.get("symbol").asText()).isEqualTo("AAPL");
    assertThat(body.get("quantity").asInt()).isEqualTo(2);
    assertThat(body.get("status").asText()).isEqualTo("PENDING");
    // Wallet maneja centavos: se redondea hacia arriba.
    assertThat(body.get("estimatedAmount").decimalValue()).isEqualByComparingTo("180.01");
    assertThat(body.has("executionPrice")).isFalse();
  }

  @Test
  void serviceTokenIsCachedBetweenCalls() {
    stub.on("POST", WALLET, r -> Reply.json(200, "{}"));
    gateway.reserve(order(Side.BUY, "180"));
    gateway.reserve(order(Side.BUY, "180"));
    assertThat(stub.to(TOKEN)).hasSize(1);
    assertThat(stub.to(WALLET)).allMatch(r -> "Bearer tok-1".equals(r.authorization()));
  }

  @Test
  void a401DiscardsTheTokenAndTheNextCallGetsANewOne() {
    AtomicInteger calls = new AtomicInteger();
    stub.on(
        "POST",
        WALLET,
        r ->
            calls.incrementAndGet() == 1
                ? Reply.problem(401, "INVALID_TOKEN", "expirado")
                : Reply.json(200, "{}"));
    assertThatThrownBy(() -> gateway.reserve(order(Side.BUY, "180"))).isInstanceOf(Unavailable.class);
    gateway.reserve(order(Side.BUY, "180"));
    assertThat(stub.to(WALLET).get(1).authorization()).isEqualTo("Bearer tok-2");
  }

  @Test
  void businessErrorsAreRejectedWithTheServiceCode() {
    stub.on("POST", WALLET, r -> Reply.problem(409, "INSUFFICIENT_FUNDS", "Saldo insuficiente"));
    assertThatThrownBy(() -> gateway.reserve(order(Side.BUY, "180")))
        .isInstanceOfSatisfying(
            Rejected.class,
            e -> {
              assertThat(e.code()).isEqualTo("INSUFFICIENT_FUNDS");
              assertThat(e.getMessage()).contains("Saldo insuficiente");
            });
  }

  @Test
  void serverErrorsAndNoResponseAreUnavailable() {
    stub.on("POST", WALLET, r -> Reply.problem(503, "DOWN", "mantenimiento"));
    assertThatThrownBy(() -> gateway.reserve(order(Side.BUY, "180"))).isInstanceOf(Unavailable.class);

    StubServer dead = new StubServer();
    String deadUrl = dead.url();
    dead.close();
    assertThatThrownBy(() -> gatewayAt(deadUrl).reserve(order(Side.BUY, "180")))
        .isInstanceOf(Unavailable.class);
  }

  @Test
  void tokenEndpointDownIsUnavailable() {
    stub.on("POST", TOKEN, r -> Reply.problem(503, "DOWN", "mantenimiento"));
    assertThatThrownBy(() -> gateway.reserve(order(Side.BUY, "180"))).isInstanceOf(Unavailable.class);
    assertThat(stub.to(WALLET)).isEmpty();
  }

  @Test
  void sellReservePostsToPortfolio() throws Exception {
    stub.on("POST", RESERVATIONS, r -> Reply.json(201, "{}"));
    Order order = order(Side.SELL, null);
    gateway.reserve(order);
    JsonNode body = json(stub.to(RESERVATIONS).get(0).body());
    assertThat(body.get("orderId").asText()).isEqualTo(order.id().toString());
    assertThat(body.get("userId").asText()).isEqualTo(ANA.toString());
    assertThat(body.get("symbol").asText()).isEqualTo("AAPL");
    assertThat(body.get("quantity").asInt()).isEqualTo(2);
    assertThat(stub.to(WALLET)).isEmpty();
  }

  @Test
  void buyReleaseCancelsInWallet() throws Exception {
    stub.on("POST", WALLET, r -> Reply.json(200, "{}"));
    gateway.release(order(Side.BUY, "180"));
    assertThat(json(stub.to(WALLET).get(0).body()).get("status").asText()).isEqualTo("CANCELLED");
  }

  @Test
  void sellReleaseIgnoresAMissingReservationButNotOtherConflicts() {
    Order order = order(Side.SELL, null);
    String path = RESERVATIONS + "/" + order.id() + "/release";
    stub.on("POST", path, r -> Reply.problem(404, "RESERVATION_NOT_FOUND", "no existe"));
    gateway.release(order); // nada apartado: nada que devolver

    stub.on("POST", path, r -> Reply.problem(409, "RESERVATION_NOT_ACTIVE", "ya liquidada"));
    assertThatThrownBy(() -> gateway.release(order))
        .isInstanceOfSatisfying(
            Rejected.class, e -> assertThat(e.code()).isEqualTo("RESERVATION_NOT_ACTIVE"));
  }

  @Test
  void buySettlementChargesWalletThenCreditsPortfolio() throws Exception {
    stub.on("POST", WALLET, r -> Reply.json(200, "{}"));
    stub.on("POST", EXECUTIONS, r -> Reply.json(201, "{}"));
    // Precio tal como sale de la base de Order (NUMERIC(24,6)).
    gateway.settle(order(Side.BUY, "180"), new BigDecimal("85.500000"));

    var business = stub.requests.stream().filter(r -> !r.path().equals(TOKEN)).toList();
    assertThat(business).extracting(StubServer.Request::path).containsExactly(WALLET, EXECUTIONS);
    JsonNode walletBody = json(business.get(0).body());
    assertThat(walletBody.get("status").asText()).isEqualTo("EXECUTED");
    // Contratos: Wallet maneja centavos y Portfolio admite máximo 4 decimales → ambos reciben 2.
    assertThat(business.get(0).body()).contains("\"executionPrice\":85.50");
    JsonNode execution = json(business.get(1).body());
    assertThat(execution.get("side").asText()).isEqualTo("BUY");
    assertThat(business.get(1).body()).contains("\"executionPrice\":85.50");
  }

  @Test
  void sellSettlementDebitsPortfolioThenCreditsWallet() {
    stub.on("POST", WALLET, r -> Reply.json(200, "{}"));
    stub.on("POST", EXECUTIONS, r -> Reply.json(201, "{}"));
    gateway.settle(order(Side.SELL, null), new BigDecimal("101"));
    var business = stub.requests.stream().filter(r -> !r.path().equals(TOKEN)).toList();
    assertThat(business).extracting(StubServer.Request::path).containsExactly(EXECUTIONS, WALLET);
  }

  @Test
  void aFailedSettlementStepStopsBeforeTheNextOne() {
    stub.on("POST", WALLET, r -> Reply.problem(503, "DOWN", "mantenimiento"));
    stub.on("POST", EXECUTIONS, r -> Reply.json(201, "{}"));
    assertThatThrownBy(() -> gateway.settle(order(Side.BUY, "180"), new BigDecimal("85")))
        .isInstanceOf(Unavailable.class);
    assertThat(stub.to(EXECUTIONS)).isEmpty();
  }
}
