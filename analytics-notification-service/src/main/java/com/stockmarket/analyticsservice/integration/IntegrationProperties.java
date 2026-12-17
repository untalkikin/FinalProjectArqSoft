package com.stockmarket.analyticsservice.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * Feeds que consume Analytics por consulta (prefijo {@code app.integration}):
 *
 * <pre>
 * ORDER_URL  → GET /internal/v1/events                 (OrderExecuted, scope orders:events:read)
 * MARKET_URL → GET /internal/v1/market/events          (PRICE_ALERT_TRIGGERED, scope market:events:read)
 * USER_SERVICE_URL · ANALYTICS_SERVICE_CLIENT_ID/SECRET → token de servicio
 * </pre>
 *
 * Un feed sin URL queda desactivado (aviso al arrancar): así el servicio sigue funcionando solo con
 * {@code POST /internal/v1/events} en pruebas aisladas. Si hay algún feed, las credenciales son obligatorias.
 */
@ConfigurationProperties(prefix = "app.integration")
public record IntegrationProperties(
        @DefaultValue("3000") long timeoutMs,
        @DefaultValue("true") boolean pollEnabled,
        @DefaultValue("100") int batchSize,
        @DefaultValue Auth auth,
        @DefaultValue Endpoint order,
        @DefaultValue Endpoint market) {

    public record Auth(String baseUrl, @DefaultValue("analytics-service") String clientId, String clientSecret) {
    }

    public record Endpoint(String baseUrl) {
        public boolean configured() {
            return StringUtils.hasText(baseUrl);
        }
    }

    public IntegrationProperties {
        if (order.configured() || market.configured()) {
            require("app.integration.auth.base-url (USER_SERVICE_URL)", auth.baseUrl());
            require("app.integration.auth.client-secret (ANALYTICS_SERVICE_CLIENT_SECRET)", auth.clientSecret());
        }
        if (timeoutMs < 100) {
            throw new IllegalStateException("app.integration.timeout-ms debe ser >= 100");
        }
        // Order admite como máximo 100 eventos por página.
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalStateException("app.integration.batch-size debe estar entre 1 y 100");
        }
    }

    private static void require(String name, String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException("Configure " + name + " para leer los feeds de Order/Market");
        }
    }
}
