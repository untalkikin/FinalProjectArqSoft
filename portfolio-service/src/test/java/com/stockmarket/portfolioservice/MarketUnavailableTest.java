package com.stockmarket.portfolioservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Escenario obligatorio "Servicio externo no disponible": el cliente HTTP real apunta a un puerto donde no escucha
 * nadie. La consulta informa el error (503 MARKET_UNAVAILABLE) en lugar de devolver un portafolio con precios
 * inventados, y no cambia ningún dato. El registro de ejecuciones no depende del Market Service y sigue funcionando.
 */
@TestPropertySource(properties = {
        "app.market.client=http",
        "app.market.base-url=http://127.0.0.1:9",
        "app.market.timeout-ms=500"})
class MarketUnavailableTest extends IntegrationTestSupport {

    @Test
    void portfolioWithPositionsReports503AndChangesNothing() throws Exception {
        givenPosition(TestTokens.ANA, "AAPL", 10, "180.00");

        portfolioOf(tokens.ana())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("MARKET_UNAVAILABLE"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.positions").doesNotExist());

        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(10);
        assertThat(averageOf(TestTokens.ANA, "AAPL")).isEqualByComparingTo("180.00");
    }

    @Test
    void emptyPortfolioDoesNotNeedTheMarketService() throws Exception {
        portfolioOf(tokens.ana())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions").isEmpty())
                .andExpect(jsonPath("$.priceSource").value("MARKET_SERVICE"));
    }

    @Test
    void executionsAreStillRegisteredWhileTheMarketIsDown() throws Exception {
        execution("ord-down", TestTokens.ANA, "BUY", "AAPL", 2, "190.00")
                .andExpect(status().isCreated());
        assertThat(quantityOf(TestTokens.ANA, "AAPL")).isEqualTo(2);
    }
}
