package com.stockmarket.analyticsservice;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * GET /api/v1/analytics/summary con datos controlados (src/test/resources/data/test-history.csv):
 * <pre>
 * H1 AAPL BUY  10 × 100 EXECUTED 2026-11-10   ← cuenta
 * H2 AAPL SELL  5 × 110 EXECUTED 2026-11-11   ← cuenta
 * H3 MSFT BUY   2 × 400 EXECUTED 2026-11-12   ← cuenta
 * H4 TSLA BUY   1 × 300 CANCELLED            ← la fase map lo descarta
 * H5 NVDA BUY   3 × 100 EXECUTED 2026-10-01   ← fuera del periodo
 * H6 AAPL HOLD                               ← fila inválida, descartada al leer
 * </pre>
 */
class AnalyticsApiTest extends IntegrationTestSupport {

    private static final String NOVEMBER = "from=2026-11-01T00:00:00Z&to=2026-12-01T00:00:00Z";

    private ResultActions summary(String query) throws Exception {
        return mvc.perform(get("/api/v1/analytics/summary?" + query)
                .header("Authorization", "Bearer " + TestJwks.userToken(ANA)));
    }

    @Test
    void withoutTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v1/analytics/summary?" + NOVEMBER))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void summaryFromCsvOnly() throws Exception {
        summary(NOVEMBER)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.from").value("2026-11-01T00:00:00Z"))
                .andExpect(jsonPath("$.totals.buys.operations").value(2))
                .andExpect(jsonPath("$.totals.buys.quantity").value(12))
                .andExpect(jsonPath("$.totals.buys.amount").value(1800.00))
                .andExpect(jsonPath("$.totals.sells.operations").value(1))
                .andExpect(jsonPath("$.totals.sells.amount").value(550.00))
                .andExpect(jsonPath("$.rankedBy").value("OPERATIONS"))
                .andExpect(jsonPath("$.topSymbols[0].symbol").value("AAPL"))
                .andExpect(jsonPath("$.topSymbols[0].operations").value(2))
                .andExpect(jsonPath("$.topSymbols[1].symbol").value("MSFT"))
                .andExpect(jsonPath("$.topSymbols.length()").value(2))
                // Evidencia de reutilización del CSV y del MapReduce
                .andExpect(jsonPath("$.processing.mapReduce.inputRecords").value(4))
                .andExpect(jsonPath("$.processing.mapReduce.csvRecords").value(4))
                .andExpect(jsonPath("$.processing.mapReduce.recordsInPeriod").value(3))
                .andExpect(jsonPath("$.processing.mapReduce.mapOutputPairs").value(6))
                .andExpect(jsonPath("$.processing.mapReduce.jobs").value(hasItem("volumen-por-simbolo")))
                .andExpect(jsonPath("$.processing.csv.available").value(true))
                .andExpect(jsonPath("$.processing.csv.validRows").value(5))
                .andExpect(jsonPath("$.processing.csv.rejectedRows").value(1));
    }

    @Test
    void liveEventsAreAddedToTheCsvHistory() throws Exception {
        publish(executedOrder("e-1", "o-1", BRUNO)); // TSLA BUY 4 × 250 el 2026-11-20

        summary(NOVEMBER)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.buys.operations").value(3))
                .andExpect(jsonPath("$.totals.buys.amount").value(2800.00))
                .andExpect(jsonPath("$.topSymbols[0].symbol").value("AAPL"))
                // TSLA y MSFT empatan a 1 operación: desempata la cantidad (4 > 2)
                .andExpect(jsonPath("$.topSymbols[1].symbol").value("TSLA"))
                .andExpect(jsonPath("$.topSymbols[2].symbol").value("MSFT"))
                .andExpect(jsonPath("$.processing.mapReduce.eventRecords").value(1));
    }

    @Test
    void duplicateEventDoesNotChangeTheSummary() throws Exception {
        publish(executedOrder("e-1", "o-1", BRUNO));
        publish(executedOrder("e-1", "o-1", BRUNO));

        summary(NOVEMBER).andExpect(jsonPath("$.totals.buys.operations").value(3));
    }

    @Test
    void rankingByAmount() throws Exception {
        summary(NOVEMBER + "&rankBy=amount&top=1")
                .andExpect(jsonPath("$.rankedBy").value("AMOUNT"))
                .andExpect(jsonPath("$.topSymbols[0].symbol").value("AAPL")) // 1000 + 550
                .andExpect(jsonPath("$.topSymbols.length()").value(1));
    }

    @Test
    void periodWithoutActivityReturnsZeros() throws Exception {
        summary("from=2025-01-01T00:00:00Z&to=2025-02-01T00:00:00Z")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.buys.operations").value(0))
                .andExpect(jsonPath("$.topSymbols.length()").value(0));
    }

    @Test
    void invalidParametersReturn400() throws Exception {
        summary("from=2026-12-01T00:00:00Z&to=2026-11-01T00:00:00Z&rankBy=popularity&top=50")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("from")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("rankBy")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("top")));

        summary("from=2020-01-01T00:00:00Z&to=2026-01-01T00:00:00Z")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("to"));

        summary("from=ayer")
                .andExpect(status().isBadRequest());
    }
}
