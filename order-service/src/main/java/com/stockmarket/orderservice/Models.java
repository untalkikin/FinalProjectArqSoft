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

  public enum Status {
    PENDING,
    EXECUTED,
    CANCELLED
  }

  public record CreateOrder(
      @NotNull Side side,
      @NotNull OrderType type,
      @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9.-]{0,9}") String symbol,
      @Min(1) @Max(1000000) int quantity,
      @DecimalMin("0.000001") @Digits(integer = 9, fraction = 6) BigDecimal limitPrice) {}

  public record QuoteEvent(
      @NotNull UUID eventId,
      @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9.-]{0,9}") String symbol,
      @NotNull @DecimalMin("0.000001") @Digits(integer = 9, fraction = 6) BigDecimal currentPrice,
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
      Instant createdAt,
      Instant updatedAt) {}

  public record Created(Order order, boolean replayed) {}

  public record QuoteResult(boolean duplicate, boolean ignoredOlderQuote, int executed) {}
}
