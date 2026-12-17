package com.stockmarket.orderservice.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.orderservice.Models.Order;
import com.stockmarket.orderservice.Models.Side;
import com.stockmarket.orderservice.TradingGateway;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Implementación real del puerto de integración: llama por HTTP a Wallet y Portfolio con el token de servicio de
 * Order. Contratos usados (ver {@code docs/contracts.md}):
 *
 * <table>
 *   <tr><th>Paso</th><th>BUY</th><th>SELL</th></tr>
 *   <tr><td>reserve</td><td>Wallet {@code order-updates} PENDING (aparta dinero)</td>
 *       <td>Portfolio {@code POST /reservations} (aparta títulos)</td></tr>
 *   <tr><td>release</td><td>Wallet {@code order-updates} CANCELLED</td>
 *       <td>Portfolio {@code POST /reservations/{id}/release}</td></tr>
 *   <tr><td>settle</td><td>Wallet EXECUTED (cobra) → Portfolio {@code executions} BUY</td>
 *       <td>Portfolio {@code executions} SELL → Wallet EXECUTED (abona)</td></tr>
 * </table>
 *
 * Errores: 400/404/409/422 son rechazos definitivos ({@link Rejected}, con el {@code code} del servicio); 401/403,
 * 5xx y sin respuesta son fallos técnicos ({@link Unavailable}).
 */
@Component
public class HttpTradingGateway implements TradingGateway {
  private final RestClient wallet;
  private final RestClient portfolio;
  private final ServiceTokenProvider tokens;
  private final ObjectMapper mapper;

  public HttpTradingGateway(
      IntegrationProperties props,
      RestClient.Builder builder,
      ServiceTokenProvider tokens,
      ObjectMapper mapper) {
    this.wallet = HttpClients.create(builder, props.wallet().baseUrl(), props.timeoutMs(), "wallet");
    this.portfolio =
        HttpClients.create(builder, props.portfolio().baseUrl(), props.timeoutMs(), "portfolio");
    this.tokens = tokens;
    this.mapper = mapper;
  }

  @Override
  public void reserve(Order order) {
    if (order.side() == Side.BUY) walletUpdate(order, "PENDING", null);
    else
      call(
          "Portfolio",
          () ->
              portfolio
                  .post()
                  .uri("/internal/v1/portfolio/reservations")
                  .headers(h -> h.setBearerAuth(tokens.token()))
                  .contentType(MediaType.APPLICATION_JSON)
                  .body(
                      Map.of(
                          "orderId", order.id().toString(),
                          "userId", order.userId().toString(),
                          "symbol", order.symbol(),
                          "quantity", order.quantity()))
                  .retrieve()
                  .toBodilessEntity());
  }

  @Override
  public void release(Order order) {
    if (order.side() == Side.BUY) {
      walletUpdate(order, "CANCELLED", null);
      return;
    }
    try {
      call(
          "Portfolio",
          () ->
              portfolio
                  .post()
                  .uri("/internal/v1/portfolio/reservations/{orderId}/release", order.id())
                  .headers(h -> h.setBearerAuth(tokens.token()))
                  .retrieve()
                  .toBodilessEntity());
    } catch (Rejected rejected) {
      // No había nada apartado (p. ej. la reserva nunca llegó a Portfolio): no hay nada que devolver.
      if (!"RESERVATION_NOT_FOUND".equals(rejected.code())) throw rejected;
    }
  }

  @Override
  public void settle(Order order, BigDecimal price) {
    if (order.side() == Side.BUY) {
      walletUpdate(order, "EXECUTED", price);
      portfolioExecution(order, price);
    } else {
      portfolioExecution(order, price);
      walletUpdate(order, "EXECUTED", price);
    }
  }

  /** Contrato Order → Wallet: los campos del PDF, más executionPrice al ejecutarse. */
  private void walletUpdate(Order order, String status, BigDecimal executionPrice) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("orderId", order.id().toString());
    body.put("userId", order.userId().toString());
    body.put("side", order.side().name());
    body.put("symbol", order.symbol());
    body.put("quantity", order.quantity());
    body.put("status", status);
    if ("PENDING".equals(status))
      // Wallet maneja centavos: se redondea hacia arriba para no reservar de menos.
      body.put("estimatedAmount", order.reservedAmount().setScale(2, RoundingMode.CEILING));
    if (executionPrice != null) body.put("executionPrice", executionPrice.setScale(2, RoundingMode.HALF_UP));
    call(
        "Wallet",
        () ->
            wallet
                .post()
                .uri("/internal/v1/wallet/order-updates")
                .headers(h -> h.setBearerAuth(tokens.token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity());
  }

  /** Contrato Order → Portfolio: orderId, userId, side, symbol, quantity, executionPrice. */
  private void portfolioExecution(Order order, BigDecimal price) {
    call(
        "Portfolio",
        () ->
            portfolio
                .post()
                .uri("/internal/v1/portfolio/executions")
                .headers(h -> h.setBearerAuth(tokens.token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                    Map.of(
                        "orderId", order.id().toString(),
                        "userId", order.userId().toString(),
                        "side", order.side().name(),
                        "symbol", order.symbol(),
                        "quantity", order.quantity(),
                        // La base de Order guarda NUMERIC(24,6); Portfolio admite máximo 4 decimales y Market
                        // cotiza con 2: se envía con 2, igual que a Wallet.
                        "executionPrice", price.setScale(2, RoundingMode.HALF_UP)))
                .retrieve()
                .toBodilessEntity());
  }

  private <T> T call(String service, Supplier<T> request) {
    try {
      return request.get();
    } catch (RestClientResponseException e) {
      int status = e.getStatusCode().value();
      if (status == 401) tokens.invalidate();
      if (status == 400 || status == 404 || status == 409 || status == 422) {
        JsonNode problem = problem(e);
        throw new Rejected(
            problem.path("code").asText(service.toUpperCase() + "_REJECTED"),
            service + ": " + problem.path("detail").asText(e.getStatusText()));
      }
      throw new Unavailable(service + " respondió " + status, e);
    } catch (RestClientException e) {
      throw new Unavailable(service + " no respondió: " + e.getMessage(), e);
    }
  }

  private JsonNode problem(RestClientResponseException e) {
    try {
      return mapper.readTree(e.getResponseBodyAsString());
    } catch (Exception ignored) {
      return mapper.createObjectNode();
    }
  }
}
