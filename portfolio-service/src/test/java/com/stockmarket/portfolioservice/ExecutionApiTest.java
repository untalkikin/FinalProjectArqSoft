package com.stockmarket.portfolioservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * Contrato Order → Portfolio: registro de ejecuciones. Cubre la actualización de la posición (precio promedio
 * ponderado), los escenarios "Evento duplicado" y "Usuario sin permiso", y que una venta imposible no deja cambios.
 */
class ExecutionApiTest extends IntegrationTestSupport {

    private long processedCount() {
        return jdbc.queryForObject("SELECT count(*) FROM processed_executions", Long.class);
    }

    @Test
    void firstBuyCreatesThePosition() throws Exception {
        execution("ord-1", TestTokens.ANA, "BUY", "aapl", 10, "180.00")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value("ord-1"))
                .andExpect(jsonPath("$.symbol").value("AAPL"))
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.position.quantity").value(10))
                .andExpect(jsonPath("$.position.averagePrice").value(180.0));

        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(10);
        assertThat(averageOf(TestTokens.ANA, "AAPL")).isEqualByComparingTo("180.0000");
    }

    @Test
    void secondBuyRecalculatesTheWeightedAverage() throws Exception {
        // (10 × 180 + 10 × 200) / 20 = 190.0000
        execution("ord-1", TestTokens.ANA, "BUY", "AAPL", 10, "180.00").andExpect(status().isCreated());
        execution("ord-2", TestTokens.ANA, "BUY", "AAPL", 10, "200.00")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.position.quantity").value(20))
                .andExpect(jsonPath("$.position.averagePrice").value(190.0));

        // (20 × 190 + 1 × 191.35) / 21 = 3991.35 / 21 = 190.0643
        execution("ord-3", TestTokens.ANA, "BUY", "AAPL", 1, "191.35").andExpect(status().isCreated());
        assertThat(averageOf(TestTokens.ANA, "AAPL")).isEqualByComparingTo("190.0643");
    }

    @Test
    void sellReducesQuantityAndKeepsTheAverage() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 20, "190.00");

        execution("ord-s", TestTokens.ANA, "SELL", "AAPL", 5, "210.00")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.position.quantity").value(15))
                .andExpect(jsonPath("$.position.averagePrice").value(190.0));
    }

    @Test
    void sellingMoreThanHeldIsRejectedWithoutChanges() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 3, "100.00");

        execution("ord-over", TestTokens.ANA, "SELL", "AAPL", 4, "190.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_POSITION"));

        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(3);
        assertThat(processedCount()).as("la ejecución rechazada no queda registrada").isZero();
    }

    @Test
    void sellingWithoutPositionIsRejected() throws Exception {
        execution("ord-none", TestTokens.ANA, "SELL", "MSFT", 1, "410.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_POSITION"));
        assertThat(quantityOf(TestTokens.ANA, "MSFT")).isNull();
    }

    @Test
    void duplicateExecutionIsNotAppliedTwice() throws Exception {
        execution("ord-dup", TestTokens.ANA, "BUY", "AAPL", 10, "180.00").andExpect(status().isCreated());

        execution("ord-dup", TestTokens.ANA, "BUY", "AAPL", 10, "180.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.position.quantity").value(10));

        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(10);
        assertThat(processedCount()).isEqualTo(1);
    }

    @Test
    void sameOrderIdWithDifferentDataIsAConflict() throws Exception {
        execution("ord-x", TestTokens.ANA, "BUY", "AAPL", 10, "180.00").andExpect(status().isCreated());

        execution("ord-x", TestTokens.ANA, "BUY", "AAPL", 11, "180.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXECUTION_CONFLICT"));
        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(10);
    }

    @Test
    void concurrentCopiesOfTheSameExecutionApplyOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> calls = IntStream.range(0, 16)
                    .<Callable<Integer>>mapToObj(i -> () -> execution("ord-race", TestTokens.ANA, "BUY", "TSLA", 10,
                            "220.00").andReturn().getResponse().getStatus())
                    .toList();
            List<Integer> statuses = pool.invokeAll(calls).stream().map(ExecutionApiTest::get).toList();
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 200).hasSize(15);
        } finally {
            pool.shutdown();
        }
        assertThat(quantityOf(TestTokens.ANA, "TSLA")).isEqualTo(10);
        assertThat(processedCount()).isEqualTo(1);
    }

    @Test
    void concurrentDifferentBuysOfTheSameSymbolAreAllApplied() throws Exception {
        // 16 compras de 1 acción a 100, 101, …, 115 → 16 acciones con promedio 107.5 (±redondeo a 4 decimales)
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> calls = IntStream.range(0, 16)
                    .<Callable<Integer>>mapToObj(i -> () -> execution("ord-c" + i, TestTokens.ANA, "BUY", "GOOGL", 1,
                            String.valueOf(100 + i)).andReturn().getResponse().getStatus())
                    .toList();
            assertThat(pool.invokeAll(calls).stream().map(ExecutionApiTest::get).toList()).containsOnly(201);
        } finally {
            pool.shutdown();
        }
        assertThat(quantityOf(TestTokens.ANA, "GOOGL")).isEqualTo(16);
        assertThat(averageOf(TestTokens.ANA, "GOOGL")).isCloseTo(new BigDecimal("107.5"), within(new BigDecimal("0.001")));
    }

    @Test
    void invalidRequestsAre400() throws Exception {
        String missing = "{\"orderId\":\"o\",\"side\":\"BUY\",\"symbol\":\"AAPL\",\"quantity\":0,\"executionPrice\":-1}";
        mvc.perform(post("/internal/v1/portfolio/executions")
                        .header("Authorization", bearer(tokens.service("portfolio:write")))
                        .contentType(MediaType.APPLICATION_JSON).content(missing))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[?(@.field == 'userId')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field == 'quantity')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field == 'executionPrice')]").exists());

        execution("o", TestTokens.ANA, "HOLD", "AAPL", 1, "10").andExpect(status().isBadRequest());
        execution("o", TestTokens.ANA, "BUY", "AAPL", 1, "10.12345").andExpect(status().isBadRequest());
        execution("o", TestTokens.ANA, "BUY", "TOO-LONG-SYMBOL", 1, "10").andExpect(status().isBadRequest());
        assertThat(processedCount()).isZero();
    }

    @Test
    void onlyOrdersServiceTokenCanRegisterExecutions() throws Exception {
        String body = "{\"orderId\":\"o\",\"userId\":\"" + TestTokens.ANA
                + "\",\"side\":\"BUY\",\"symbol\":\"AAPL\",\"quantity\":1,\"executionPrice\":1}";
        mvc.perform(post("/internal/v1/portfolio/executions").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        for (String token : List.of(tokens.ana(), tokens.admin(), tokens.service("market:events:read"))) {
            mvc.perform(post("/internal/v1/portfolio/executions").header("Authorization", bearer(token))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isForbidden());
        }
        assertThat(processedCount()).isZero();
    }

    private static Integer get(Future<Integer> f) {
        try {
            return f.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
