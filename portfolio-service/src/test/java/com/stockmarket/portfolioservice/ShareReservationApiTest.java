package com.stockmarket.portfolioservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Contrato Order → Portfolio para VENTAS: apartar títulos al crear la orden, liberarlos si se cancela y consumirlos
 * al ejecutarse. Cubre idempotencia, doble venta, cancelar tras ejecutar y concurrencia.
 */
class ShareReservationApiTest extends IntegrationTestSupport {

    private ResultActions reserve(String orderId, UUID userId, String symbol, long quantity) throws Exception {
        return mvc.perform(post("/internal/v1/portfolio/reservations")
                .header("Authorization", bearer(tokens.service("portfolio:write")))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"orderId":"%s","userId":"%s","symbol":"%s","quantity":%d}"""
                        .formatted(orderId, userId, symbol, quantity)));
    }

    private ResultActions release(String orderId) throws Exception {
        return mvc.perform(post("/internal/v1/portfolio/reservations/{id}/release", orderId)
                .header("Authorization", bearer(tokens.service("portfolio:write"))));
    }

    private long reserved(UUID userId, String symbol) {
        return jdbc.queryForObject("SELECT reserved_quantity FROM positions WHERE user_id = ? AND symbol = ?",
                Long.class, userId, symbol);
    }

    @Test
    void reserveSetsSharesAsideAndIsIdempotent() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");

        reserve("sell-1", TestTokens.ANA, "aapl", 4)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.symbol").value("AAPL"))
                .andExpect(jsonPath("$.availableQuantity").value(6))
                .andExpect(jsonPath("$.reservedQuantity").value(4));

        // Reintento de Order (timeout): mismo resultado, sin apartar otra vez.
        reserve("sell-1", TestTokens.ANA, "AAPL", 4)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reservedQuantity").value(4));
        assertThat(reserved(TestTokens.ANA, "AAPL")).isEqualTo(4);

        reserve("sell-1", TestTokens.ANA, "AAPL", 5)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void twoPendingSellsCannotCommitTheSameShares() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");
        reserve("sell-a", TestTokens.ANA, "AAPL", 7).andExpect(status().isCreated());

        reserve("sell-b", TestTokens.ANA, "AAPL", 4)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_POSITION"));
        // Una venta sin reserva tampoco puede tocar los títulos apartados.
        execution("sell-direct", TestTokens.ANA, "SELL", "AAPL", 4, "200.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_POSITION"));
        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(10);
    }

    @Test
    void reservingWithoutPositionIsRejected() throws Exception {
        reserve("sell-none", TestTokens.ANA, "MSFT", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_POSITION"));
    }

    @Test
    void releaseReturnsSharesOnceAndCannotBeExecutedAfterwards() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");
        reserve("sell-c", TestTokens.ANA, "AAPL", 3).andExpect(status().isCreated());

        release("sell-c")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED"))
                .andExpect(jsonPath("$.availableQuantity").value(10));
        release("sell-c").andExpect(status().isOk()); // idempotente
        assertThat(reserved(TestTokens.ANA, "AAPL")).isZero();

        // Una orden cancelada no se puede ejecutar.
        execution("sell-c", TestTokens.ANA, "SELL", "AAPL", 3, "200.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_NOT_ACTIVE"));
        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(10);
    }

    @Test
    void executingAReservedSellConsumesTheReservation() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");
        reserve("sell-d", TestTokens.ANA, "AAPL", 4).andExpect(status().isCreated());

        execution("sell-d", TestTokens.ANA, "SELL", "AAPL", 4, "200.00")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.position.quantity").value(6))
                .andExpect(jsonPath("$.position.averagePrice").value(180.0));
        assertThat(reserved(TestTokens.ANA, "AAPL")).isZero();

        mvc.perform(get("/internal/v1/portfolio/reservations/{id}", "sell-d")
                        .header("Authorization", bearer(tokens.service("portfolio:write"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"));
        // Ya ejecutada: no se puede liberar ni volver a reservar.
        release("sell-d")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_NOT_ACTIVE"));
        reserve("sell-d", TestTokens.ANA, "AAPL", 4).andExpect(status().isOk());
    }

    @Test
    void releasingUnknownReservationIs404() throws Exception {
        release("no-existe")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
    }

    @Test
    void reservationsRequireTheServiceScope() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");
        mvc.perform(post("/internal/v1/portfolio/reservations")
                        .header("Authorization", bearer(tokens.ana()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"orderId":"x","userId":"%s","symbol":"AAPL","quantity":1}"""
                                .formatted(TestTokens.ANA)))
                .andExpect(status().isForbidden());
    }

    @Test
    void concurrentReservationsNeverOversell() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");
        int parallel = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(parallel);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < parallel; i++) {
                String orderId = "sell-par-" + i;
                results.add(pool.submit(() -> {
                    start.await();
                    return reserve(orderId, TestTokens.ANA, "AAPL", 3).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            int created = 0;
            for (Future<Integer> f : results) {
                created += f.get() == 201 ? 1 : 0;
            }
            // 10 títulos / 3 por orden = 3 reservas como máximo.
            assertThat(created).isEqualTo(3);
            assertThat(reserved(TestTokens.ANA, "AAPL")).isEqualTo(9);
        } finally {
            pool.shutdownNow();
        }
    }
}
