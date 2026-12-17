package com.stockmarket.orderservice;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class Models {
  private Models() {}

  public enum Side {
    BUY,
    SELL
  }

  public enum OrderType {
    LIMIT,
    MARKET
  }

  /**
   * Máquina de estados de la orden (saga coordinada por Order con Wallet y Portfolio):
   *
   * <pre>
   * RESERVING ──reserva OK──▶ PENDING ──precio alcanza el límite──▶ EXECUTING ──Wallet+Portfolio OK──▶ EXECUTED
   *     │                        └──cancelación──▶ CANCELLING ──liberación OK──▶ CANCELLED
   *     ├──rechazo de negocio (saldo/títulos insuficientes)──▶ REJECTED
   *     └──sin respuesta más de 30 s──▶ ABORTING ──liberación OK──▶ REJECTED
   * </pre>
   *
   * Los estados en gerundio son transitorios: la llamada remota está en curso o se reintenta sola
   * (RecoveryJob). Las llamadas remotas son idempotentes por orderId, así que reintentar es seguro.
   */
  public enum Status {
    RESERVING,
    PENDING,
    EXECUTING,
    EXECUTED,
    CANCELLING,
    CANCELLED,
    ABORTING,
    REJECTED
  }

  /** Precios con 2 decimales: Wallet maneja centavos y Market cotiza con 2 decimales. */
  public record CreateOrder(
      @NotNull Side side,
      @NotNull OrderType type,
      @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9.-]{0,9}") String symbol,
      @Min(1) @Max(1000000) int quantity,
      @DecimalMin("0.01") @Digits(integer = 9, fraction = 2) BigDecimal limitPrice) {}

  public record QuoteEvent(
      @NotNull UUID eventId,
      @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9.-]{0,9}") String symbol,
      @NotNull @DecimalMin("0.01") @Digits(integer = 9, fraction = 2) BigDecimal currentPrice,
      @NotNull Instant timestamp) {}

  public record Order(
      UUID id,
      UUID userId,
      Side side,
      OrderType type,
      String symbol,
      int quantity,
      BigDecimal limitPrice,
      BigDecimal reservedAmount,
      Status status,
      BigDecimal executionPrice,
      String rejectionCode,
      String rejectionMessage,
      Instant createdAt,
      Instant updatedAt) {}

  public record Created(Order order, boolean replayed) {}

  public record QuoteResult(boolean duplicate, boolean ignoredOlderQuote, int executed) {}
}
