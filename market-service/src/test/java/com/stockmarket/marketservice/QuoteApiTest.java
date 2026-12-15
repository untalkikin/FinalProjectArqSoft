package com.stockmarket.marketservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** Catálogo, consulta de cotización y variación porcentual con precios controlados. */
class QuoteApiTest extends IntegrationTestSupport {

    @Test
    void catalogKeepsAtLeastThreeSimulatedStocks() throws Exception {
        mvc.perform(get("/api/v1/market/stocks").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].symbol").value("AAPL"))
                .andExpect(jsonPath("$[0].simulated").value(true));
    }

    @Test
    void quoteShowsCurrentPriceAndZeroVariationAtOpen() throws Exception {
        mvc.perform(get("/api/v1/market/quotes/AAPL").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value("AAPL"))
                .andExpect(jsonPath("$.currentPrice").value(100.00))
                .andExpect(jsonPath("$.changePercent").value(0.00))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void controlledPriceChangeIsReflectedInQuote() throws Exception {
        setPrice("AAPL", "110.00").andExpect(status().isOk());
        setPrice("AAPL", "94.50").andExpect(status().isOk());

        mvc.perform(get("/api/v1/market/quotes/aapl").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPrice").value(94.50))
                .andExpect(jsonPath("$.previousPrice").value(110.00))
                .andExpect(jsonPath("$.openPrice").value(100.00))
                .andExpect(jsonPath("$.change").value(-5.50))
                .andExpect(jsonPath("$.changePercent").value(-5.50));
    }

    @Test
    void priceChangeRecordsPriceUpdatedEventWithContractFields() throws Exception {
        setPrice("MSFT", "101.25").andExpect(status().isOk());

        assertThat(countEvents("PRICE_UPDATED")).isEqualTo(1);
        String payload = jdbc.queryForObject("SELECT payload::text FROM market_events WHERE event_type = 'PRICE_UPDATED'",
                String.class);
        JsonNode data = mapper.readTree(payload);
        assertThat(data.get("symbol").asText()).isEqualTo("MSFT");
        assertThat(data.get("currentPrice").decimalValue()).isEqualByComparingTo("101.25");
        assertThat(data.get("previousPrice").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(data.hasNonNull("timestamp")).isTrue();
    }

    @Test
    void severalQuotesAtOnce() throws Exception {
        mvc.perform(get("/api/v1/market/quotes").param("symbols", "msft, AAPL")
                        .header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].symbol").value("AAPL"))
                .andExpect(jsonPath("$[1].symbol").value("MSFT"));

        mvc.perform(get("/api/v1/market/quotes").param("symbols", "AAPL,NOPE")
                        .header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STOCK_NOT_FOUND"));
    }

    @Test
    void unknownSymbolIs404() throws Exception {
        mvc.perform(get("/api/v1/market/quotes/NOPE").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STOCK_NOT_FOUND"));
        setPrice("NOPE", "10.00").andExpect(status().isNotFound());
    }

    @Test
    void invalidControlledPricesAreRejectedWithoutChanges() throws Exception {
        setPrice("AAPL", "0").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        setPrice("AAPL", "-5").andExpect(status().isBadRequest());
        setPrice("AAPL", "10.123").andExpect(status().isBadRequest());
        setPrice("AAPL", "null").andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT current_price FROM stocks WHERE symbol = 'AAPL'", java.math.BigDecimal.class))
                .isEqualByComparingTo("100.00");
        assertThat(countEvents("PRICE_UPDATED")).isZero();
    }
}
