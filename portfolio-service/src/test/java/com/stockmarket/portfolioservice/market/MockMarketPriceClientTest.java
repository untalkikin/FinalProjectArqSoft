package com.stockmarket.portfolioservice.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stockmarket.portfolioservice.error.PortfolioException;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

class MockMarketPriceClientTest {

    private final MockMarketPriceClient client =
            new MockMarketPriceClient(MockMarketPriceClient.DEFAULT_PRICES, Clock.systemUTC());

    @Test
    void returnsTheAgreedFixedPrices() {
        assertThat(client.currentPrices(List.of("AAPL", "TSLA")))
                .hasSize(2)
                .hasEntrySatisfying("AAPL", q -> assertThat(q.currentPrice()).isEqualByComparingTo("190.00"))
                .hasEntrySatisfying("TSLA", q -> assertThat(q.currentPrice()).isEqualByComparingTo("220.00"));
    }

    @Test
    void unknownSymbolIsMarketUnavailable() {
        assertThatThrownBy(() -> client.currentPrices(List.of("NFLX")))
                .isInstanceOfSatisfying(PortfolioException.class,
                        e -> assertThat(e.getCode()).isEqualTo("MARKET_UNAVAILABLE"));
    }
}
