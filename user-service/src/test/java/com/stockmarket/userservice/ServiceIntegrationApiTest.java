package com.stockmarket.userservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Integración entre servicios desde el User Service (RS256, PostgreSQL real):
 * <ul>
 *   <li>Tokens de servicio (client credentials) con mínimo privilegio y sin identidad de usuario.</li>
 *   <li>User → Wallet: el registro abre la cartera; si Wallet falla, el registro se revierte completo.</li>
 * </ul>
 * Wallet se sustituye por un servidor HTTP de prueba que registra lo que recibe (solo en esta prueba).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
class ServiceIntegrationApiTest {

    static final String ISSUER = "https://users.test.invalid";
    static final String ORDER_SECRET = "order-secret-0123456789";

    record Received(String method, String path, String authorization, String correlationId) {
    }

    static final HttpServer WALLET;
    static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
    static final AtomicInteger WALLET_STATUS = new AtomicInteger(201);

    static {
        try {
            WALLET = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        WALLET.createContext("/", exchange -> {
            RECEIVED.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("X-Correlation-ID")));
            byte[] body = "{}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(WALLET_STATUS.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        WALLET.start();
    }

    @AfterAll
    static void stopWallet() {
        WALLET.stop(0);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("app.security.token.signing-key-path", TestSigningKey::path);
        registry.add("app.security.jwt.issuer", () -> ISSUER);
        registry.add("app.security.jwt.audiences", () -> "stockmarket");
        registry.add("app.auth.service-clients.order-service.secret", () -> ORDER_SECRET);
        registry.add("app.integration.wallet.base-url",
                () -> "http://127.0.0.1:" + WALLET.getAddress().getPort());
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JwtDecoder decoder;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM user_identities");
        jdbc.update("DELETE FROM user_profiles");
        RECEIVED.clear();
        WALLET_STATUS.set(201);
    }

    private ResultActions serviceToken(String clientId, String secret, String scope) throws Exception {
        Map<String, String> body = scope == null
                ? Map.of("clientId", clientId, "clientSecret", secret)
                : Map.of("clientId", clientId, "clientSecret", secret, "scope", scope);
        return mvc.perform(post("/api/v1/auth/service-token").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private ResultActions register(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                        "email", email, "password", "Secret123", "displayName", "Usuario"))));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    // ------------------------------------------------------------------ tokens de servicio

    @Test
    void serviceTokenCarriesOnlyItsScopesAndNoUserIdentity() throws Exception {
        JsonNode body = json(serviceToken("order-service", ORDER_SECRET, null)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.expires_in").value(900))
                .andExpect(jsonPath("$.scope").value("wallet:write portfolio:write market:events:read")));

        // Firma, iss y aud válidos para el propio emisor.
        Jwt jwt = decoder.decode(body.get("access_token").asText());
        assertThat(jwt.getSubject()).isEqualTo("order-service");
        assertThat(jwt.getClaimAsString("client_id")).isEqualTo("order-service");
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("wallet:write portfolio:write market:events:read");
        assertThat(jwt.hasClaim("user_id")).isFalse();
        assertThat(jwt.hasClaim("roles")).isFalse();
    }

    @Test
    void wrongSecretAndUnknownClientAreIndistinguishable() throws Exception {
        serviceToken("order-service", "secreto-incorrecto-123", null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CLIENT"));
        serviceToken("no-existe", ORDER_SECRET, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CLIENT"));
        // analytics-service no tiene secreto en esta prueba: queda deshabilitado.
        serviceToken("analytics-service", ORDER_SECRET, null)
                .andExpect(status().isUnauthorized());
    }

    @Test
    void scopeCanBeNarrowedButNeverWidened() throws Exception {
        serviceToken("order-service", ORDER_SECRET, "wallet:write")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("wallet:write"));
        serviceToken("order-service", ORDER_SECRET, "wallet:write users:provision")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_SCOPE"));
    }

    @Test
    void serviceTokenCannotActAsAdmin() throws Exception {
        String token = json(serviceToken("order-service", ORDER_SECRET, null)).get("access_token").asText();
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ User → Wallet

    @Test
    void registerOpensTheWalletWithAServiceToken() throws Exception {
        String userId = json(register("carla@test.invalid")
                .andExpect(status().isCreated())).get("userId").asText();

        assertThat(RECEIVED).hasSize(1);
        Received call = RECEIVED.getFirst();
        assertThat(call.method()).isEqualTo("PUT");
        assertThat(call.path()).isEqualTo("/internal/v1/wallet/accounts/" + userId);
        assertThat(call.correlationId()).isNotBlank();
        Jwt jwt = decoder.decode(call.authorization().substring("Bearer ".length()));
        assertThat(jwt.getSubject()).isEqualTo("user-service");
        assertThat(jwt.getClaimAsString("scope")).isEqualTo("wallet:write");
        assertThat(jwt.hasClaim("user_id")).isFalse();
    }

    @Test
    void registerIsRolledBackWhenWalletFails() throws Exception {
        WALLET_STATUS.set(503);
        register("dario@test.invalid")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("WALLET_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class)).isZero();

        // Nada quedó a medias: con Wallet disponible, el mismo email se registra normalmente.
        WALLET_STATUS.set(201);
        register("dario@test.invalid").andExpect(status().isCreated());
    }
}
