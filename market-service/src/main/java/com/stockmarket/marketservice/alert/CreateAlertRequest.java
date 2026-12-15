package com.stockmarket.marketservice.alert;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Alta de alerta. {@code condition} es opcional: si no se indica, se deduce comparando el objetivo con el precio
 * actual (ver {@link AlertCondition#inferFrom}).
 */
public record CreateAlertRequest(
        @NotBlank @Size(max = 10) String symbol,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 15, fraction = 2) BigDecimal targetPrice,
        AlertCondition condition) {
}
