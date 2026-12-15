package com.stockmarket.marketservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Feed interno de eventos: permisos, orden, paginación por 'after', filtro por tipo y eventId únicos. */
class EventFeedTest extends IntegrationTestSupport {

    private static final String FEED = "/internal/v1/market/events";

    @Test
    void requiresEventsScope() throws Exception {
        mvc.perform(get(FEED)).andExpect(status().isUnauthorized());
        mvc.perform(get(FEED).header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isForbidden());
        mvc.perform(get(FEED).header("Authorization", bearer(tokens.service("market:events:read"))))
                .andExpect(status().isOk());
    }

    @Test
    void otherInternalRoutesAreDenied() throws Exception {
        mvc.perform(get("/internal/v1/anything").header("Authorization", bearer(tokens.service("market:events:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void readsEventsInOrderWithPagingAndTypeFilter() throws Exception {
        createAlert(tokens.ana(), "{\"symbol\":\"AAPL\",\"targetPrice\":102}");
        setPrice("AAPL", "101.00");
        setPrice("AAPL", "102.00"); // dispara la alerta
        setPrice("MSFT", "99.00");
        String svc = bearer(tokens.service("market:events:read"));

        JsonNode all = json(mvc.perform(get(FEED).header("Authorization", svc)).andExpect(status().isOk()));
        assertThat(all.get("events").size()).isEqualTo(4);
        Set<String> ids = new HashSet<>();
        long previous = 0;
        for (JsonNode e : all.get("events")) {
            assertThat(e.get("sequence").asLong()).isGreaterThan(previous);
            previous = e.get("sequence").asLong();
            assertThat(ids.add(e.get("eventId").asText())).as("eventId único").isTrue();
            assertThat(e.hasNonNull("occurredAt")).isTrue();
        }
        assertThat(all.get("nextAfter").asLong()).isEqualTo(previous);
        assertThat(all.get("events").get(2).get("eventType").asText()).isEqualTo("PRICE_ALERT_TRIGGERED");

        long afterFirst = all.get("events").get(0).get("sequence").asLong();
        mvc.perform(get(FEED).param("after", String.valueOf(afterFirst)).param("limit", "2").header("Authorization", svc))
                .andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[0].data.currentPrice").value(102.00));

        mvc.perform(get(FEED).param("type", "price_alert_triggered").header("Authorization", svc))
                .andExpect(jsonPath("$.events.length()").value(1))
                .andExpect(jsonPath("$.events[0].data.userId").value(TestTokens.ANA.toString()))
                .andExpect(jsonPath("$.events[0].data.targetPrice").value(102.00));

        mvc.perform(get(FEED).param("after", String.valueOf(previous)).header("Authorization", svc))
                .andExpect(jsonPath("$.events.length()").value(0))
                .andExpect(jsonPath("$.nextAfter").value(previous));
    }

    @Test
    void invalidParametersAre400() throws Exception {
        String svc = bearer(tokens.service("market:events:read"));
        mvc.perform(get(FEED).param("limit", "0").header("Authorization", svc)).andExpect(status().isBadRequest());
        mvc.perform(get(FEED).param("limit", "501").header("Authorization", svc)).andExpect(status().isBadRequest());
        mvc.perform(get(FEED).param("after", "-1").header("Authorization", svc)).andExpect(status().isBadRequest());
        mvc.perform(get(FEED).param("type", "FOO").header("Authorization", svc)).andExpect(status().isBadRequest());
        mvc.perform(get(FEED).param("after", "abc").header("Authorization", svc)).andExpect(status().isBadRequest());
    }
}
