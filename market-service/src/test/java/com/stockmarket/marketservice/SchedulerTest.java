package com.stockmarket.marketservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.stockmarket.marketservice.security.JwtProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Simulador periódico real (cada 200 ms): los precios cambian solos y se puede pausar. */
@SpringBootTest(properties = {
        "app.market.simulator.enabled=true",
        "app.market.simulator.interval-ms=200",
        "app.market.simulator.initial-delay-ms=0"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(PostgresTestcontainersConfig.class)
@DirtiesContext
class SchedulerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtProperties jwtProperties;

    private long priceEvents() {
        return jdbc.queryForObject("SELECT count(*) FROM market_events WHERE event_type = 'PRICE_UPDATED'", Long.class);
    }

    private long distinctSymbolsChanged() {
        return jdbc.queryForObject("SELECT count(DISTINCT symbol) FROM market_events WHERE event_type = 'PRICE_UPDATED'",
                Long.class);
    }

    @Test
    void pricesChangePeriodicallyAndSimulatorCanBePaused() throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (priceEvents() < 15 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }
        assertThat(priceEvents()).as("al menos 3 ticks").isGreaterThanOrEqualTo(15);
        assertThat(distinctSymbolsChanged()).as("al menos tres acciones").isGreaterThanOrEqualTo(3);

        String admin = "Bearer " + new TestTokens(jwtProperties).admin();
        mvc.perform(put("/api/v1/market/admin/simulator").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"running\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false))
                .andExpect(jsonPath("$.scheduled").value(true));
        Thread.sleep(500); // deja terminar un tick en curso
        long paused = priceEvents();
        Thread.sleep(1_000);
        assertThat(priceEvents()).as("pausado: sin ticks").isEqualTo(paused);

        mvc.perform(put("/api/v1/market/admin/simulator").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"running\":true}"))
                .andExpect(jsonPath("$.running").value(true));
        deadline = System.currentTimeMillis() + 10_000;
        while (priceEvents() == paused && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }
        assertThat(priceEvents()).isGreaterThan(paused);
    }
}
