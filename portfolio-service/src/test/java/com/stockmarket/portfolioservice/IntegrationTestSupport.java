package com.stockmarket.portfolioservice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.portfolioservice.security.JwtProperties;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base de las pruebas de integración: PostgreSQL real (Testcontainers) con las migraciones Flyway, perfil 'local'
 * (JWT HS256) y precios del mock acordado (AAPL 190, MSFT 410, GOOGL 165, AMZN 180, TSLA 220), para no depender del
 * Market Service. Antes de cada prueba se borran las posiciones y las ejecuciones registradas (también los datos
 * semilla del perfil local), así cada prueba parte de un portafolio vacío.
 */
@SpringBootTest(properties = "app.market.client=mock")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(PostgresTestcontainersConfig.class)
public abstract class IntegrationTestSupport {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected ObjectMapper mapper;

    @Autowired
    private JwtProperties jwtProperties;

    protected TestTokens tokens;

    @BeforeEach
    void resetPortfolio() {
        tokens = new TestTokens(jwtProperties);
        jdbc.update("DELETE FROM share_reservations");
        jdbc.update("DELETE FROM processed_executions");
        jdbc.update("DELETE FROM positions");
    }

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    /** Posición directa en la BD (datos controlados para probar los cálculos). */
    protected void givenPosition(UUID userId, String symbol, long quantity, String averagePrice) {
        jdbc.update("INSERT INTO positions (user_id, symbol, quantity, average_price) VALUES (?, ?, ?, ?)",
                userId, symbol, quantity, new BigDecimal(averagePrice));
    }

    /** Llama a la ruta interna como lo haría Order, con su token de servicio. */
    protected ResultActions execution(String orderId, UUID userId, String side, String symbol, long quantity,
                                      String price) throws Exception {
        String body = """
                {"orderId":"%s","userId":"%s","side":"%s","symbol":"%s","quantity":%d,"executionPrice":%s}"""
                .formatted(orderId, userId, side, symbol, quantity, price);
        return mvc.perform(post("/internal/v1/portfolio/executions")
                .header("Authorization", bearer(tokens.service("portfolio:write")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    protected ResultActions portfolioOf(String token) throws Exception {
        return mvc.perform(get("/api/v1/portfolio/me").header("Authorization", bearer(token)));
    }

    protected JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected Long quantityOf(UUID userId, String symbol) {
        return jdbc.query("SELECT quantity FROM positions WHERE user_id = ? AND symbol = ?",
                rs -> rs.next() ? rs.getLong(1) : null, userId, symbol);
    }

    protected BigDecimal averageOf(UUID userId, String symbol) {
        return jdbc.queryForObject("SELECT average_price FROM positions WHERE user_id = ? AND symbol = ?",
                BigDecimal.class, userId, symbol);
    }
}
