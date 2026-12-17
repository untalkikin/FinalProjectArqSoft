package com.stockmarket.portfolioservice.market;

import com.stockmarket.portfolioservice.logging.OutboundLoggingInterceptor;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Elige la fuente de precios según {@code app.market.client} ({@code http} o {@code mock}). */
@Configuration
public class MarketClientConfig {

    @Bean
    MarketPriceClient marketPriceClient(MarketProperties props, RestClient.Builder builder, Clock clock) {
        return switch (props.client().trim().toLowerCase()) {
            case "mock" -> new MockMarketPriceClient(MockMarketPriceClient.DEFAULT_PRICES, clock);
            case "http" -> {
                SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                factory.setConnectTimeout(Duration.ofMillis(props.timeoutMs()));
                factory.setReadTimeout(Duration.ofMillis(props.timeoutMs()));
                yield new HttpMarketPriceClient(builder.baseUrl(props.baseUrl()).requestFactory(factory)
                        .requestInterceptor(new OutboundLoggingInterceptor("market")).build());
            }
            default -> throw new IllegalStateException("MARKET_CLIENT_MODE debe ser 'http' o 'mock'");
        };
    }
}
