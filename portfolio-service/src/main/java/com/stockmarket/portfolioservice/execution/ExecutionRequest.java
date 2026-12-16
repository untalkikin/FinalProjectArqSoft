package com.stockmarket.portfolioservice.execution;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Ejecución de una orden (contrato Order → Portfolio, PDF §4): {@code orderId, userId, side, symbol, quantity,
 * executionPrice}. Cualquier otro campo que envíe Order (por ejemplo {@code status}) se ignora.
 */
public record ExecutionRequest(
        @NotBlank @Size(max = 64) String orderId,
        @NotNull UUID userId,
        @NotNull Side side,
        @NotBlank @Pattern(regexp = "^[A-Za-z][A-Za-z0-9.]{0,9}$", message = "debe ser un símbolo de 1 a 10 caracteres")
        String symbol,
        @NotNull @Positive Long quantity,
        @NotNull @DecimalMin(value = "0.0001") @Digits(integer = 15, fraction = 4) BigDecimal executionPrice) {
}
