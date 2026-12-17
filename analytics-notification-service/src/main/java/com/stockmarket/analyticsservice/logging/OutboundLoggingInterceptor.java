package com.stockmarket.analyticsservice.logging;

import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Registra en consola cada llamada HTTP que este servicio HACE a otro y le propaga el {@code X-Correlation-ID}:
 *
 * <pre>HTTP OUT [market] GET http://market-service:8082/api/v1/market/quotes?symbols=AAPL -> 201 (14 ms)</pre>
 */
public class OutboundLoggingInterceptor implements ClientHttpRequestInterceptor {

    private static final Logger log = LoggerFactory.getLogger("http");
    private final String target;

    public OutboundLoggingInterceptor(String target) {
        this.target = target;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String cid = MDC.get(HttpLoggingFilter.MDC_KEY);
        if (cid != null) {
            request.getHeaders().set(HttpLoggingFilter.HEADER, cid);
        }
        long start = System.nanoTime();
        try {
            ClientHttpResponse response = execution.execute(request, body);
            log.info("HTTP OUT [{}] {} {} -> {} ({} ms)", target, request.getMethod(), request.getURI(),
                    response.getStatusCode().value(), (System.nanoTime() - start) / 1_000_000);
            return response;
        } catch (IOException e) {
            log.warn("HTTP OUT [{}] {} {} -> SIN RESPUESTA ({} ms): {}", target, request.getMethod(),
                    request.getURI(), (System.nanoTime() - start) / 1_000_000, e.getMessage());
            throw e;
        }
    }
}
