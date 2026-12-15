package com.stockmarket.marketservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.stockmarket.marketservice.simulator.PriceModel;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * Tick del simulador con un modelo de precios CONTROLADO (+1.00 por tick): todas las acciones simuladas cambian,
 * se registra un PRICE_UPDATED por acción, se evalúan alertas, y un fallo a mitad del tick no deja cambios parciales.
 */
@Import(SimulatorTickTest.Config.class)
class SimulatorTickTest extends IntegrationTestSupport {

    /** +1.00 por tick; si {@code failOn} coincide con el símbolo, lanza un error (fallo controlado). */
    static class ControlledPriceModel implements PriceModel {
        volatile String failOn;

        @Override
        public BigDecimal nextPrice(String symbol, BigDecimal currentPrice) {
            if (symbol.equals(failOn)) {
                throw new IllegalStateException("Fallo simulado al calcular " + symbol);
            }
            return currentPrice.add(BigDecimal.ONE);
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        ControlledPriceModel controlledPriceModel() {
            return new ControlledPriceModel();
        }
    }

    @Autowired
    ControlledPriceModel model;

    @AfterEach
    void clearFailure() {
        model.failOn = null;
    }

    private List<BigDecimal> prices() {
        return jdbc.queryForList("SELECT current_price FROM stocks ORDER BY symbol", BigDecimal.class);
    }

    @Test
    void tickUpdatesEverySimulatedStock() throws Exception {
        mvc.perform(post("/api/v1/market/admin/simulator/tick").header("Authorization", bearer(tokens.admin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes.length()").value(5))
                .andExpect(jsonPath("$.quotes[0].currentPrice").value(101.00))
                .andExpect(jsonPath("$.quotes[0].changePercent").value(1.00));

        assertThat(prices()).hasSize(5).allSatisfy(p -> assertThat(p).isEqualByComparingTo("101.00"));
        assertThat(countEvents("PRICE_UPDATED")).isEqualTo(5);
    }

    @Test
    void tickEvaluatesAlerts() throws Exception {
        createAlert(tokens.ana(), "{\"symbol\":\"TSLA\",\"targetPrice\":102}");
        mvc.perform(post("/api/v1/market/admin/simulator/tick").header("Authorization", bearer(tokens.admin())))
                .andExpect(jsonPath("$.alertsTriggered").value(0));
        mvc.perform(post("/api/v1/market/admin/simulator/tick").header("Authorization", bearer(tokens.admin())))
                .andExpect(jsonPath("$.alertsTriggered").value(1));
        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).isEqualTo(1);
    }

    @Test
    void failedTickLeavesNoPartialChanges() throws Exception {
        createAlert(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":101}");
        model.failOn = "MSFT"; // AAPL (y su alerta) se procesan antes que MSFT en el mismo tick

        mvc.perform(post("/api/v1/market/admin/simulator/tick").header("Authorization", bearer(tokens.admin())))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        assertThat(prices()).allSatisfy(p -> assertThat(p).isEqualByComparingTo("100.00"));
        assertThat(countEvents("PRICE_UPDATED")).isZero();
        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM price_alerts", String.class)).isEqualTo("ACTIVE");
    }
}
