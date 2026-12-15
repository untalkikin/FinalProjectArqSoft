package com.stockmarket.marketservice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.marketservice.security.JwtProperties;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Base de las pruebas de integración: PostgreSQL real (Testcontainers) con las migraciones Flyway, perfil 'local'
 * (JWT HS256) y el simulador periódico DESACTIVADO, para trabajar con precios controlados. Antes de cada prueba todas
 * las acciones quedan en 100.00 y se borran alertas y eventos.
 */
@SpringBootTest(properties = "app.market.simulator.enabled=false")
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
    void resetMarket() {
        tokens = new TestTokens(jwtProperties);
        jdbc.update("DELETE FROM market_events");
        jdbc.update("DELETE FROM price_alerts");
        jdbc.update("UPDATE stocks SET current_price = 100.00, previous_price = 100.00, open_price = 100.00, "
                + "session_date = ?", LocalDate.now(ZoneId.of("America/Mexico_City")));
    }

    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    protected ResultActions setPrice(String symbol, String price) throws Exception {
        return mvc.perform(put("/api/v1/market/admin/stocks/" + symbol + "/price")
                .header("Authorization", bearer(tokens.admin()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":" + price + "}"));
    }

    protected ResultActions createAlert(String token, String body) throws Exception {
        return mvc.perform(post("/api/v1/market/alerts")
                .header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    protected long countEvents(String type) {
        return jdbc.queryForObject("SELECT count(*) FROM market_events WHERE event_type = ?", Long.class, type);
    }

    protected JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }
}
