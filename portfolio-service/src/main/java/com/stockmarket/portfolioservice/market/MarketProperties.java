package com.stockmarket.portfolioservice.market;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Origen de los precios actuales (prefijo {@code app.market}).
 *
 * <ul>
 *   <li>{@code client}: {@code http} consulta el Market Service; {@code mock} usa precios fijos (demo aislada).</li>
 *   <li>{@code baseUrl}: URL base del Market Service.</li>
 *   <li>{@code timeoutMs}: tiempo máximo de conexión y de lectura; al superarlo se responde 503.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.market")
public record MarketProperties(@DefaultValue("http") String client,
                               @DefaultValue("http://localhost:8082") String baseUrl,
                               @DefaultValue("2000") long timeoutMs) {

    public MarketProperties {
        if (timeoutMs < 100) {
            throw new IllegalStateException("MARKET_TIMEOUT_MS debe ser de al menos 100 ms");
        }
    }
}
