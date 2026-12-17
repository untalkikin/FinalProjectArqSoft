package com.stockmarket.orderservice.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * Servicios con los que se integra Order (prefijo {@code app.integration}). Todos son obligatorios: sin simuladores,
 * Order no puede operar sin Wallet, Portfolio, Market y el emisor de tokens (User Service).
 *
 * <pre>
 * USER_SERVICE_URL · ORDER_SERVICE_CLIENT_ID · ORDER_SERVICE_CLIENT_SECRET   → token de servicio
 * WALLET_URL · PORTFOLIO_URL · MARKET_URL                                     → llamadas de negocio
 * </pre>
 */
@ConfigurationProperties(prefix = "app.integration")
public record IntegrationProperties(
    @DefaultValue("3000") long timeoutMs,
    @DefaultValue Auth auth,
    @DefaultValue Endpoint wallet,
    @DefaultValue Endpoint portfolio,
    @DefaultValue Market market) {

  public record Auth(String baseUrl, @DefaultValue("order-service") String clientId, String clientSecret) {}

  public record Endpoint(String baseUrl) {}

  public record Market(
      String baseUrl,
      @DefaultValue("true") boolean pollEnabled,
      @DefaultValue("200") int batchSize) {}

  public IntegrationProperties {
    require("app.integration.auth.base-url (USER_SERVICE_URL)", auth.baseUrl());
    require("app.integration.auth.client-secret (ORDER_SERVICE_CLIENT_SECRET)", auth.clientSecret());
    require("app.integration.wallet.base-url (WALLET_URL)", wallet.baseUrl());
    require("app.integration.portfolio.base-url (PORTFOLIO_URL)", portfolio.baseUrl());
    require("app.integration.market.base-url (MARKET_URL)", market.baseUrl());
    if (timeoutMs < 100) throw new IllegalStateException("app.integration.timeout-ms debe ser >= 100");
    if (market.batchSize() < 1 || market.batchSize() > 500)
      throw new IllegalStateException("app.integration.market.batch-size debe estar entre 1 y 500");
  }

  private static void require(String name, String value) {
    if (!StringUtils.hasText(value))
      throw new IllegalStateException(
          "Configure " + name + ": Order se integra con los servicios reales (no hay simuladores)");
  }
}
