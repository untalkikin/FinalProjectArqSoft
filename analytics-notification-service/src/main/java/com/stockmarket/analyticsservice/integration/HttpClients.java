package com.stockmarket.analyticsservice.integration;

import com.stockmarket.analyticsservice.logging.OutboundLoggingInterceptor;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Clientes HTTP con tiempo máximo y registro de cada llamada saliente en consola. */
final class HttpClients {

    private HttpClients() {
    }

    static RestClient create(RestClient.Builder builder, String baseUrl, long timeoutMs, String target) {
        Duration timeout = Duration.ofMillis(timeoutMs);
        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build());
        factory.setReadTimeout(timeout);
        return builder.clone()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .requestInterceptor(new OutboundLoggingInterceptor(target))
                .build();
    }
}
