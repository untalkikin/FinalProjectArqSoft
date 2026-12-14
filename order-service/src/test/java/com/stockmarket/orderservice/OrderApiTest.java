package com.stockmarket.orderservice;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = "spring.datasource.url=jdbc:h2:mem:api-tests;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@ActiveProfiles("local")
class OrderApiTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper mapper;
  @Autowired JdbcTemplate db;
  @Autowired DemoTradingGateway demo;
  static final String ANA = DemoTradingGateway.ANA.toString();
  static final String BRUNO = DemoTradingGateway.BRUNO.toString();
  static final String BODY =
      """
      {"side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":2,"limitPrice":90}
      """;
  String token;

  @BeforeEach
  void setup() throws Exception {
    for (String table :
        List.of(
            "demo_movements",
            "demo_positions",
            "demo_wallets",
            "outbox",
            "processed_events",
            "quotes",
            "orders")) db.update("DELETE FROM " + table);
    demo.seed();
    token = token(ANA, "");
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

  String create() throws Exception {
    String result =
        mvc.perform(
                post("/api/v1/orders")
                    .header("Authorization", "Bearer " + token)
                    .header("Idempotency-Key", UUID.randomUUID())
                    .contentType("application/json")
                    .content(BODY))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    return mapper.readTree(result).get("id").asText();
  }

  @Test
  void completeHttpDemoWithRealJwtAndDuplicateQuote() throws Exception {
    String id = create();
    String serviceToken = token(ANA, "market:publish orders:events:read");
    String event =
        mapper.writeValueAsString(
            Map.of(
                "eventId",
                UUID.randomUUID(),
                "symbol",
                "AAPL",
                "currentPrice",
                85,
                "timestamp",
                Instant.now().toString()));
    mvc.perform(
            post("/internal/v1/quotes")
                .header("Authorization", "Bearer " + serviceToken)
                .contentType("application/json")
                .content(event))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.executed").value(1));
    mvc.perform(
            post("/internal/v1/quotes")
                .header("Authorization", "Bearer " + serviceToken)
                .contentType("application/json")
                .content(event))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.duplicate").value(true));
    mvc.perform(get("/api/v1/orders/" + id).header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("EXECUTED"));
    mvc.perform(get("/dev/wallet").header("Authorization", "Bearer " + token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.available").value(9830))
        .andExpect(jsonPath("$.reserved").value(0));
    mvc.perform(get("/internal/v1/events").header("Authorization", "Bearer " + serviceToken))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[1].type").value("OrderExecuted"));
  }

  @Test
  void cancellationAndRepeatedCancellationAreIdempotent() throws Exception {
    String id = create();
    for (int i = 0; i < 2; i++)
      mvc.perform(
              post("/api/v1/orders/" + id + "/cancel").header("Authorization", "Bearer " + token))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.status").value("CANCELLED"));
    mvc.perform(get("/dev/wallet").header("Authorization", "Bearer " + token))
        .andExpect(jsonPath("$.available").value(10000))
        .andExpect(jsonPath("$.reserved").value(0));
  }

  @Test
  void noTokenIs401() throws Exception {
    mvc.perform(get("/api/v1/orders"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void wrongSignatureIs401() throws Exception {
    mvc.perform(
            get("/api/v1/orders")
                .header(
                    "Authorization", "Bearer " + token.substring(0, token.length() - 5) + "wrong"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void endUserCannotPublishQuoteOrReadIntegrationEvents() throws Exception {
    mvc.perform(
            post("/internal/v1/quotes")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/internal/v1/events").header("Authorization", "Bearer " + token))
        .andExpect(status().isForbidden());
  }

  @Test
  void cannotGetOrCancelAnotherUsersOrder() throws Exception {
    String id = create();
    String other = token(BRUNO, "");
    mvc.perform(get("/api/v1/orders/" + id).header("Authorization", "Bearer " + other))
        .andExpect(status().isNotFound());
    mvc.perform(post("/api/v1/orders/" + id + "/cancel").header("Authorization", "Bearer " + other))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/orders").header("Authorization", "Bearer " + other))
        .andExpect(content().json("[]"));
  }

  @Test
  void doesNotTrustCallerSuppliedUserId() throws Exception {
    mvc.perform(
            post("/api/v1/orders")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "unknown-field")
                .contentType("application/json")
                .content(BODY.replace("{", "{\"userId\":\"" + BRUNO + "\",")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void userIdClaimIsRequiredInsteadOfSubjectFallback() throws Exception {
    mvc.perform(get("/api/v1/orders").with(jwt().jwt(jwt -> jwt.subject(ANA))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("USER_ID_REQUIRED"));
  }

  @Test
  void requiresIdempotencyKey() throws Exception {
    mvc.perform(
            post("/api/v1/orders")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json")
                .content(BODY))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
  }

  @Test
  void replayCreateDoesNotReserveAgain() throws Exception {
    for (int i = 0; i < 2; i++)
      mvc.perform(
              post("/api/v1/orders")
                  .header("Authorization", "Bearer " + token)
                  .header("Idempotency-Key", "repeat")
                  .contentType("application/json")
                  .content(BODY))
          .andExpect(status().is(i == 0 ? 201 : 200));
    assertThat(db.queryForObject("SELECT COUNT(*) FROM orders", Integer.class)).isEqualTo(1);
  }

  @Test
  void validatesPricesQuantityEnumAndSymbols() throws Exception {
    for (String body :
        List.of(
            BODY.replace("90", "0"),
            BODY.replace("90", "-1"),
            BODY.replace("90", "1.1234567"),
            BODY.replace("2,", "0,"),
            BODY.replace("2,", "1000001,"),
            BODY.replace("BUY", "INVALID"),
            BODY.replace("AAPL", "../../bad"),
            BODY.replace(",\"limitPrice\":90", ""))) {
      mvc.perform(
              post("/api/v1/orders")
                  .header("Authorization", "Bearer " + token)
                  .header("Idempotency-Key", UUID.randomUUID())
                  .contentType("application/json")
                  .content(body))
          .andExpect(status().isBadRequest());
    }
  }

  @Test
  void validatesPaginationAndMalformedJson() throws Exception {
    mvc.perform(get("/api/v1/orders?limit=100000").header("Authorization", "Bearer " + token))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/orders?offset=-1").header("Authorization", "Bearer " + token))
        .andExpect(status().isBadRequest());
    mvc.perform(
            post("/api/v1/orders")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "bad-json")
                .contentType("application/json")
                .content("{"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void normalizesLowercaseSymbols() throws Exception {
    mvc.perform(
            post("/api/v1/orders")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", "lowercase")
                .contentType("application/json")
                .content(BODY.replace("AAPL", "aapl")))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.symbol").value("AAPL"));
  }
}
