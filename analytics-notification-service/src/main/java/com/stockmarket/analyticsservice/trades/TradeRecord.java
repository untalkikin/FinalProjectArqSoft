package com.stockmarket.analyticsservice.trades;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * Una operación (compra o venta) con los campos del contrato Order → Analytics/Notification:
 * {@code orderId, userId, symbol, side, quantity, executionPrice, status} más la fecha de ejecución.
 * Es la entrada común del MapReduce, venga del CSV histórico o de un evento en vivo.
 *
 * @param userId puede ser nulo en filas antiguas del CSV que no lo traen
 */
public record TradeRecord(String orderId,
                          String userId,
                          String symbol,
                          TradeSide side,
                          long quantity,
                          BigDecimal executionPrice,
                          String status,
                          Instant executedAt,
                          Source source) {

    public static final String STATUS_EXECUTED = "EXECUTED";

    public TradeRecord {
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(executionPrice, "executionPrice");
        Objects.requireNonNull(executedAt, "executedAt");
        Objects.requireNonNull(source, "source");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity debe ser mayor que 0");
        }
        if (executionPrice.signum() <= 0) {
            throw new IllegalArgumentException("executionPrice debe ser mayor que 0");
        }
        symbol = symbol.trim().toUpperCase(Locale.ROOT);
        status = status == null || status.isBlank() ? STATUS_EXECUTED : status.trim().toUpperCase(Locale.ROOT);
    }

    public boolean isExecuted() {
        return STATUS_EXECUTED.equals(status);
    }

    /** Importe de la operación: cantidad × precio de ejecución. */
    public BigDecimal amount() {
        return executionPrice.multiply(BigDecimal.valueOf(quantity));
    }

    /** Origen del registro (se informa en la evidencia de procesamiento). */
    public enum Source {
        CSV_HISTORY,
        LIVE_EVENT
    }
}
