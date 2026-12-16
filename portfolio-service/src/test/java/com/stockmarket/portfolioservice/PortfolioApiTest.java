package com.stockmarket.portfolioservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Consulta de portafolio enriquecida (funcionalidad principal) con precios controlados del mock acordado:
 * AAPL 190.00, MSFT 410.00, GOOGL 165.00, AMZN 180.00, TSLA 220.00. Cada caso indica la cuenta hecha a mano.
 */
class PortfolioApiTest extends IntegrationTestSupport {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private void givenAnaExamplePortfolio() {
        givenPosition(TestTokens.ANA, "MSFT", 2, "400.00");
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");
        givenPosition(TestTokens.ANA, "TSLA", 5, "250.00");
    }

    @Test
    void showsEachPositionWithValueAndReturnOrderedByMarketValue() throws Exception {
        givenAnaExamplePortfolio();

        String body = portfolioOf(tokens.ana())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(TestTokens.ANA.toString()))
                .andExpect(jsonPath("$.priceSource").value("MOCK"))
                .andExpect(jsonPath("$.valuedAt").exists())
                .andReturn().getResponse().getContentAsString();
        JsonNode p = mapper.readTree(body).get("positions");

        // Orden por valor actual: AAPL 1900.00 > TSLA 1100.00 > MSFT 820.00
        List<String> symbols = new ArrayList<>();
        p.forEach(n -> symbols.add(n.get("symbol").asText()));
        assertThat(symbols).containsExactly("AAPL", "TSLA", "MSFT");

        // AAPL: 10 × 180 = 1800.00 ; 10 × 190 = 1900.00 ; +100.00 ; 100 / 1800 × 100 = 5.56 % ; 1900 / 3820 = 49.74 %
        JsonNode aapl = p.get(0);
        assertThat(aapl.get("quantity").asLong()).isEqualTo(10);
        assertThat(aapl.get("averagePrice").decimalValue()).isEqualByComparingTo("180.00");
        assertThat(aapl.get("currentPrice").decimalValue()).isEqualByComparingTo("190.00");
        assertThat(aapl.get("priceTimestamp").isNull()).isFalse();
        assertThat(aapl.get("costBasis").decimalValue()).isEqualByComparingTo("1800.00");
        assertThat(aapl.get("marketValue").decimalValue()).isEqualByComparingTo("1900.00");
        assertThat(aapl.get("unrealizedPnL").decimalValue()).isEqualByComparingTo("100.00");
        assertThat(aapl.get("returnPercent").decimalValue()).isEqualByComparingTo("5.56");
        assertThat(aapl.get("weightPercent").decimalValue()).isEqualByComparingTo("49.74");

        // TSLA (pérdida): 5 × 250 = 1250.00 ; 5 × 220 = 1100.00 ; −150.00 ; −12.00 %
        JsonNode tsla = p.get(1);
        assertThat(tsla.get("unrealizedPnL").decimalValue()).isEqualByComparingTo("-150.00");
        assertThat(tsla.get("returnPercent").decimalValue()).isEqualByComparingTo("-12.00");

        // Totales: costo 3850.00 ; valor 3820.00 ; −30.00 ; −30 / 3850 × 100 = −0.78 %
        JsonNode totals = mapper.readTree(body).get("totals");
        assertThat(totals.get("costBasis").decimalValue()).isEqualByComparingTo("3850.00");
        assertThat(totals.get("marketValue").decimalValue()).isEqualByComparingTo("3820.00");
        assertThat(totals.get("unrealizedPnL").decimalValue()).isEqualByComparingTo("-30.00");
        assertThat(totals.get("returnPercent").decimalValue()).isEqualByComparingTo("-0.78");

        // Los importes se muestran con 2 decimales.
        assertThat(body).contains("\"marketValue\":1900.00", "\"returnPercent\":-0.78");
    }

    @Test
    void emptyPortfolioReturnsZeroTotals() throws Exception {
        portfolioOf(tokens.ana())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions").isEmpty())
                .andExpect(jsonPath("$.totals.marketValue").value(0.0))
                .andExpect(jsonPath("$.totals.returnPercent").value(0.0));
    }

    @Test
    void executionsRegisteredByOrderAreReflectedInTheValuation() throws Exception {
        // Compra 10 @ 180 y 10 @ 200 → 20 @ 190 ; con precio 190 la ganancia es 0.00
        execution("ord-1", TestTokens.ANA, "BUY", "AAPL", 10, "180.00").andExpect(status().isCreated());
        execution("ord-2", TestTokens.ANA, "BUY", "AAPL", 10, "200.00").andExpect(status().isCreated());

        portfolioOf(tokens.ana())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions[0].symbol").value("AAPL"))
                .andExpect(jsonPath("$.positions[0].quantity").value(20))
                .andExpect(jsonPath("$.positions[0].averagePrice").value(190.0))
                .andExpect(jsonPath("$.positions[0].costBasis").value(3800.0))
                .andExpect(jsonPath("$.positions[0].marketValue").value(3800.0))
                .andExpect(jsonPath("$.positions[0].unrealizedPnL").value(0.0));

        // Venta de 5: la cantidad baja a 15 y el promedio no cambia (190)
        execution("ord-3", TestTokens.ANA, "SELL", "AAPL", 5, "195.00").andExpect(status().isCreated());
        portfolioOf(tokens.ana())
                .andExpect(jsonPath("$.positions[0].quantity").value(15))
                .andExpect(jsonPath("$.positions[0].averagePrice").value(190.0));
    }

    @Test
    void closedPositionsAreNotShown() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 3, "100.00");
        execution("ord-close", TestTokens.ANA, "SELL", "AAPL", 3, "190.00").andExpect(status().isCreated());

        portfolioOf(tokens.ana())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions").isEmpty());
    }

    @Test
    void eachUserOnlySeesTheirOwnPositions() throws Exception {
        givenAnaExamplePortfolio();
        givenPosition(TestTokens.BRUNO, "GOOGL", 20, "150.00");

        portfolioOf(tokens.bruno())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(TestTokens.BRUNO.toString()))
                .andExpect(jsonPath("$.positions.length()").value(1))
                .andExpect(jsonPath("$.positions[0].symbol").value("GOOGL"));
    }

    @Test
    void investorCannotQueryAnotherUsersPortfolio() throws Exception {
        givenAnaExamplePortfolio();

        mvc.perform(get("/api/v1/portfolio/users/{id}", TestTokens.ANA).header("Authorization", bearer(tokens.bruno())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void adminCanQueryAnyUsersPortfolio() throws Exception {
        givenAnaExamplePortfolio();

        mvc.perform(get("/api/v1/portfolio/users/{id}", TestTokens.ANA).header("Authorization", bearer(tokens.admin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(TestTokens.ANA.toString()))
                .andExpect(jsonPath("$.totals.returnPercent").value(-0.78));
    }

    @Test
    void serviceTokenWithoutUserIdCannotAskForItsPortfolio() throws Exception {
        portfolioOf(tokens.service("portfolio:write"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("USER_ID_REQUIRED"));
    }

    @Test
    void invalidUserIdInAdminRouteIs400() throws Exception {
        mvc.perform(get("/api/v1/portfolio/users/not-a-uuid").header("Authorization", bearer(tokens.admin())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void amountsMatchTheCalculatorRounding() throws Exception {
        // 3 × 33.3333 = 99.9999 → 100.00 ; 3 × 33.3333 con precio 180 (AMZN) = 540.00 ; +440.00 ; 440 / 100 = 440.00 %
        givenPosition(TestTokens.ANA, "AMZN", 3, "33.3333");

        JsonNode p = json(portfolioOf(tokens.ana()).andExpect(status().isOk())).get("positions").get(0);
        assertThat(p.get("costBasis").decimalValue()).isEqualByComparingTo(d("100.00"));
        assertThat(p.get("marketValue").decimalValue()).isEqualByComparingTo(d("540.00"));
        assertThat(p.get("unrealizedPnL").decimalValue()).isEqualByComparingTo(d("440.00"));
        assertThat(p.get("returnPercent").decimalValue()).isEqualByComparingTo(d("440.00"));
        assertThat(p.get("averagePrice").decimalValue()).isEqualByComparingTo(d("33.33"));
    }
}
