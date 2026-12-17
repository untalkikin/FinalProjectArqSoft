package com.stockmarket.orderservice;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** API HTTP de Order: JWT, scopes, propiedad de las órdenes, validación e idempotencia. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(FakeTradingGateway.Config.class)
class OrderApiTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate db;
  @Autowired FakeTradingGateway trading;

  static final String ANA = FakeTradingGateway.ANA.toString();
  static final String BRUNO = FakeTradingGateway.BRUNO.toString();
  static final String BODY =
      """
      {"side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":2,"limitPrice":90}
      """;
  String token;

  @BeforeEach
  void setup() throws Exception {
    for (String table : List.of("outbox", "processed_events", "quotes", "orders"))
      db.update("DELETE FROM " + table);
    trading.reset();
    token = token(ANA, "");
    quote("100").andExpect(status().isOk());
  }

  String token(String user, String scope) throws Exception {
    String result =
        mvc.perform(post("/dev/tokens").param("userId", user).param("scope", scope))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return mapper.readTree(result).get("access_token").asText();
  }

  ResultActions create(String key, String body) throws Exception {
    return mvc.perform(
        post("/api/v1/orders")
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", key)
            .contentType("application/json")
            .content(body));
  }

  ResultActions quote(String price) throws Exception {
    return mvc.perform(
        post("/internal/v1/quotes")
            .header("Authorization", "Bearer " + token(ANA, "market:publish"))
            .contentType("application/json")
            .content(
                """
                {"eventId":"%s","symbol":"AAPL","currentPrice":%s,"timestamp":"%s"}
                """
                    .formatted(UUID.randomUUID(), price, Instant.now())));
  }

  String createdId() throws Exception {
    String json =
        create(UUID.randomUUID().toString(), BODY)
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return mapper.readTree(json).get("id").asText();
  }

  @Test
  void createReturns201WithLocationAndReplayReturns200() throws Exception {
    create("compra-001", BODY)
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", startsWith("/api/v1/orders/")))
        .andExpect(header().string("Idempotency-Replayed", "false"))
        .andExpect(header().exists("X-Correlation-ID"))
        .andExpect(jsonPath("$.status").value("PENDING"))
        .andExpect(jsonPath("$.userId").value(ANA))
        .andExpect(jsonPath("$.reservedAmount").value(180));
    create("compra-001", BODY)
        .andExpect(status().isOk())
        .andExpect(header().string("Idempotency-Replayed", "true"));
  }

  @Test
  void insufficientFundsIs409WithTheWalletCode() throws Exception {
    create("compra-cara", """
        {"side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":1000,"limitPrice":90}
        """)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
  }

  @Test
  void walletDownIs503AndNothingIsConfirmed() throws Exception {
    trading.failNext("reserve");
    create("compra-503", BODY)
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("TRADING_DEPENDENCY_UNAVAILABLE"));
  }

  @Test
  void ownersSeeTheirOrdersAndOthersGet404() throws Exception {
    String id = createdId();
    mvc.perform(get("/api/v1/orders/" + id).header("Authorization", "Bearer " + token))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/orders").header("Authorization", "Bearer " + token))
        .andExpect(jsonPath("$.length()").value(1));
    String bruno = token(BRUNO, "");
    mvc.perform(get("/api/v1/orders/" + id).header("Authorization", "Bearer " + bruno))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
    mvc.perform(post("/api/v1/orders/" + id + "/cancel").header("Authorization", "Bearer " + bruno))
        .andExpect(status().isNotFound());
  }

  @Test
  void cancelReturnsCancelledAndIsIdempotent() throws Exception {
    String id = createdId();
    for (int i = 0; i < 2; i++)
      mvc.perform(post("/api/v1/orders/" + id + "/cancel").header("Authorization", "Bearer " + token))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.status").value("CANCELLED"));
  }

  @Test
  void quoteEndpointExecutesMatchingOrders() throws Exception {
    String id = createdId();
    quote("85").andExpect(status().isOk()).andExpect(jsonPath("$.executed").value(1));
    mvc.perform(get("/api/v1/orders/" + id).header("Authorization", "Bearer " + token))
        .andExpect(jsonPath("$.status").value("EXECUTED"))
        .andExpect(jsonPath("$.executionPrice").value(85));
  }

  @Test
  void securityRules() throws Exception {
    mvc.perform(get("/api/v1/orders")).andExpect(status().isUnauthorized());
    // Ruta interna sin el scope: 403.
    mvc.perform(get("/internal/v1/events").header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden());
    mvc.perform(
            get("/internal/v1/events")
                .header("Authorization", "Bearer " + token(ANA, "orders:events:read")))
        .andExpect(status().isOk());
  }

  @Test
  void validationErrors() throws Exception {
    create("k-precio", """
        {"side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":2,"limitPrice":90.123}
        """)
        .andExpect(status().isBadRequest());
    create("k-market", """
        {"side":"BUY","type":"MARKET","symbol":"AAPL","quantity":2,"limitPrice":90}
        """)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_LIMIT_PRICE"));
    mvc.perform(
            post("/api/v1/orders")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content(BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
  }
}
