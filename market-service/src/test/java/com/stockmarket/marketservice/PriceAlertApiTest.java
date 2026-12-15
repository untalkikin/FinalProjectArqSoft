package com.stockmarket.marketservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Alerta de precio objetivo: creación, disparo único con precios controlados, propiedad y cancelación. */
class PriceAlertApiTest extends IntegrationTestSupport {

    private String alertId(String token, String body) throws Exception {
        return json(createAlert(token, body).andExpect(status().isCreated())).get("alertId").asText();
    }

    private JsonNode alertEventPayload() throws Exception {
        return mapper.readTree(jdbc.queryForObject(
                "SELECT payload::text FROM market_events WHERE event_type = 'PRICE_ALERT_TRIGGERED'", String.class));
    }

    @Test
    void alertTriggersOnceWhenTargetIsReached() throws Exception {
        createAlert(tokens.ana(), "{\"symbol\":\"aapl\",\"targetPrice\":105.00}")
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.symbol").value("AAPL"))
                .andExpect(jsonPath("$.condition").value("ABOVE"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.userId").value(TestTokens.ANA.toString()));

        setPrice("AAPL", "104.99").andExpect(jsonPath("$.alertsTriggered").value(0));
        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).isZero();

        setPrice("AAPL", "105.40").andExpect(jsonPath("$.alertsTriggered").value(1));
        setPrice("AAPL", "107.00").andExpect(jsonPath("$.alertsTriggered").value(0));
        setPrice("AAPL", "103.00");
        setPrice("AAPL", "108.00").andExpect(jsonPath("$.alertsTriggered").value(0));

        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).as("se dispara una sola vez").isEqualTo(1);
        JsonNode data = alertEventPayload();
        assertThat(data.get("symbol").asText()).isEqualTo("AAPL");
        assertThat(data.get("userId").asText()).isEqualTo(TestTokens.ANA.toString());
        assertThat(data.get("targetPrice").decimalValue()).isEqualByComparingTo("105.00");
        assertThat(data.get("currentPrice").decimalValue()).isEqualByComparingTo("105.40");

        mvc.perform(get("/api/v1/market/alerts").param("status", "TRIGGERED")
                        .header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].triggeredPrice").value(105.40))
                .andExpect(jsonPath("$[0].triggeredAt").exists());
    }

    @Test
    void belowTargetIsInferredAndTriggersOnDrop() throws Exception {
        String id = alertId(tokens.ana(), "{\"symbol\":\"TSLA\",\"targetPrice\":95}");
        setPrice("TSLA", "96.00");
        setPrice("TSLA", "94.50").andExpect(jsonPath("$.alertsTriggered").value(1));

        mvc.perform(get("/api/v1/market/alerts/" + id).header("Authorization", bearer(tokens.ana())))
                .andExpect(jsonPath("$.condition").value("BELOW"))
                .andExpect(jsonPath("$.status").value("TRIGGERED"))
                .andExpect(jsonPath("$.triggeredPrice").value(94.50));
    }

    @Test
    void explicitConditionIsRespected() throws Exception {
        // Objetivo 90 con ABOVE: ya se cumple con el precio actual (100) y se dispara al crearla.
        createAlert(tokens.ana(), "{\"symbol\":\"MSFT\",\"targetPrice\":90,\"condition\":\"ABOVE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("TRIGGERED"))
                .andExpect(jsonPath("$.triggeredPrice").value(100.00));
        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).isEqualTo(1);
    }

    @Test
    void targetEqualToCurrentPriceTriggersImmediately() throws Exception {
        createAlert(tokens.ana(), "{\"symbol\":\"AMZN\",\"targetPrice\":100.00}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("TRIGGERED"));
    }

    @Test
    void usersOnlySeeAndCancelTheirOwnAlerts() throws Exception {
        String anas = alertId(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":120}");
        alertId(tokens.bruno(), "{\"symbol\":\"AAPL\",\"targetPrice\":130}");

        mvc.perform(get("/api/v1/market/alerts").header("Authorization", bearer(tokens.bruno())))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(TestTokens.BRUNO.toString()));

        mvc.perform(get("/api/v1/market/alerts/" + anas).header("Authorization", bearer(tokens.bruno())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));
        mvc.perform(delete("/api/v1/market/alerts/" + anas).header("Authorization", bearer(tokens.bruno())))
                .andExpect(status().isNotFound());

        mvc.perform(delete("/api/v1/market/alerts/" + anas).header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelledAt").exists());
        mvc.perform(delete("/api/v1/market/alerts/" + anas).header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALERT_NOT_ACTIVE"));
    }

    @Test
    void cancelledAlertDoesNotTrigger() throws Exception {
        String id = alertId(tokens.ana(), "{\"symbol\":\"GOOGL\",\"targetPrice\":110}");
        mvc.perform(delete("/api/v1/market/alerts/" + id).header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk());

        setPrice("GOOGL", "115.00").andExpect(jsonPath("$.alertsTriggered").value(0));
        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).isZero();
    }

    @Test
    void concurrentPriceChangesTriggerTheAlertOnlyOnce() throws Exception {
        alertId(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":105}");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> calls = java.util.stream.IntStream.range(0, 16)
                    .<Callable<Integer>>mapToObj(i -> () -> setPrice("AAPL", "106." + (10 + i))
                            .andReturn().getResponse().getStatus())
                    .toList();
            for (Future<Integer> f : pool.invokeAll(calls)) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdown();
        }
        assertThat(countEvents("PRICE_UPDATED")).isEqualTo(16);
        assertThat(countEvents("PRICE_ALERT_TRIGGERED")).isEqualTo(1);
    }

    @Test
    void invalidAlertsAreRejected() throws Exception {
        createAlert(tokens.ana(), "{\"symbol\":\"AAPL\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("targetPrice"));
        createAlert(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":0}").andExpect(status().isBadRequest());
        createAlert(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":1.001}").andExpect(status().isBadRequest());
        createAlert(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":10,\"condition\":\"SIDEWAYS\"}")
                .andExpect(status().isBadRequest());
        createAlert(tokens.ana(), "{\"symbol\":\"NOPE\",\"targetPrice\":10}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STOCK_NOT_FOUND"));
        mvc.perform(get("/api/v1/market/alerts").param("status", "FOO").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM price_alerts", Long.class)).isZero();
    }

    @Test
    void serviceTokenWithoutUserIdCannotUseAlerts() throws Exception {
        createAlert(tokens.service("market:events:read"), "{\"symbol\":\"AAPL\",\"targetPrice\":110}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("USER_ID_REQUIRED"));
    }
}
