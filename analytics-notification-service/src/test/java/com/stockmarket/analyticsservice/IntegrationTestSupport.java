package com.stockmarket.analyticsservice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Modo integración: sin perfil 'local', JWT RS256 validados contra un JWKS por HTTP, PostgreSQL real
 * (Testcontainers) y un CSV histórico de prueba con valores controlados.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
abstract class IntegrationTestSupport {

    static final UUID ANA = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID BRUNO = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.security.jwt.jwk-set-uri", TestJwks::jwkSetUri);
        registry.add("app.security.jwt.issuer", () -> TestJwks.ISSUER);
        registry.add("app.security.jwt.audiences", () -> TestJwks.AUDIENCE);
        registry.add("app.analytics.history-csv", () -> "classpath:data/test-history.csv");
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected ObjectMapper mapper;

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM trade_events");
        jdbc.update("DELETE FROM processed_events");
    }

    /** Evento ORDER_EXECUTED con los campos del contrato Order → Analytics/Notification. */
    protected static Map<String, Object> orderEvent(String eventId, String orderId, UUID userId, String symbol,
                                                    String side, int quantity, String price, String status,
                                                    String occurredAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", orderId);
        payload.put("userId", userId.toString());
        payload.put("symbol", symbol);
        payload.put("side", side);
        payload.put("quantity", quantity);
        payload.put("executionPrice", price);
        payload.put("status", status);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", eventId);
        event.put("eventType", "ORDER_EXECUTED");
        event.put("occurredAt", occurredAt);
        event.put("payload", payload);
        return event;
    }

    protected static Map<String, Object> executedOrder(String eventId, String orderId, UUID userId) {
        return orderEvent(eventId, orderId, userId, "TSLA", "BUY", 4, "250.00", "EXECUTED", "2026-11-20T15:00:00Z");
    }

    protected static Map<String, Object> priceAlert(String eventId, UUID userId) {
        return Map.of("eventId", eventId, "eventType", "PRICE_ALERT_TRIGGERED", "occurredAt", "2026-11-20T15:00:00Z",
                "payload", Map.of("symbol", "AAPL", "currentPrice", 151.2, "targetPrice", 150, "userId",
                        userId.toString()));
    }

    protected ResultActions publish(String token, Object event) throws Exception {
        return mvc.perform(post("/internal/v1/events")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(event)));
    }

    protected ResultActions publish(Object event) throws Exception {
        return publish(TestJwks.serviceToken(), event);
    }

    protected JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected long count(String table) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
        return n == null ? 0 : n;
    }
}
