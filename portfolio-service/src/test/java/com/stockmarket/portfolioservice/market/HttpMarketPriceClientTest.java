package com.stockmarket.portfolioservice.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.stockmarket.portfolioservice.error.PortfolioException;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Cliente del Market Service contra un servidor simulado (sin Docker): contrato y escenario "servicio no disponible". */
class HttpMarketPriceClientTest {

    private static final String QUOTES_URL = "http://market.test/api/v1/market/quotes?symbols=AAPL,MSFT";

    private MockRestServiceServer server;
    private HttpMarketPriceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://market.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpMarketPriceClient(builder.build());
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsCurrentPriceFromQuotesAndIgnoresExtraFields() {
        server.expect(requestTo(QUOTES_URL)).andRespond(withSuccess("""
                [ {"symbol":"AAPL","name":"Apple Inc.","currentPrice":191.35,"changePercent":0.71,
                   "timestamp":"2026-12-10T22:41:05.123Z"},
                  {"symbol":"MSFT","name":"Microsoft Corporation","currentPrice":410.00,
                   "timestamp":"2026-12-10T22:41:05.123Z"} ]
                """, MediaType.APPLICATION_JSON));

        Map<String, MarketQuote> prices = client.currentPrices(List.of("AAPL", "MSFT"));

        assertThat(prices.get("AAPL").currentPrice()).isEqualByComparingTo(new BigDecimal("191.35"));
        assertThat(prices.get("MSFT").currentPrice()).isEqualByComparingTo(new BigDecimal("410.00"));
        assertThat(prices.get("AAPL").timestamp()).isNotNull();
        server.verify();
    }

    @Test
    void relaysTheUserToken() {
        Jwt jwt = Jwt.withTokenValue("user-token").header("alg", "HS256").subject("local-ana")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        server.expect(requestTo(QUOTES_URL))
                .andExpect(header("Authorization", "Bearer user-token"))
                .andRespond(withSuccess("""
                        [ {"symbol":"AAPL","currentPrice":190.00}, {"symbol":"MSFT","currentPrice":410.00} ]
                        """, MediaType.APPLICATION_JSON));

        client.currentPrices(List.of("AAPL", "MSFT"));

        server.verify();
    }

    @Test
    void serverErrorIsReportedAsMarketUnavailable() {
        server.expect(requestTo(QUOTES_URL)).andRespond(withServerError());

        assertThatThrownBy(() -> client.currentPrices(List.of("AAPL", "MSFT")))
                .isInstanceOfSatisfying(PortfolioException.class,
                        e -> assertThat(e.getCode()).isEqualTo("MARKET_UNAVAILABLE"));
    }

    @Test
    void timeoutIsReportedAsMarketUnavailable() {
        server.expect(requestTo(QUOTES_URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> client.currentPrices(List.of("AAPL", "MSFT")))
                .isInstanceOfSatisfying(PortfolioException.class,
                        e -> assertThat(e.getStatus().value()).isEqualTo(503));
    }

    @Test
    void missingSymbolInResponseIsNotAPartialResult() {
        server.expect(requestTo(QUOTES_URL)).andRespond(withSuccess("""
                [ {"symbol":"AAPL","currentPrice":190.00} ]
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.currentPrices(List.of("AAPL", "MSFT")))
                .isInstanceOf(PortfolioException.class)
                .hasMessageContaining("MSFT");
    }

    @Test
    void noSymbolsMeansNoCall() {
        assertThat(client.currentPrices(List.of())).isEmpty();
        server.verify();
    }
}
