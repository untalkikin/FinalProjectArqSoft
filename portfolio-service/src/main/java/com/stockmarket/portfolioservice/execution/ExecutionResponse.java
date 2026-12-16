package com.stockmarket.portfolioservice.execution;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Resultado del registro de una ejecución.
 *
 * @param applied  {@code true} si esta llamada modificó la posición (201); {@code false} si el {@code orderId} ya
 *                 estaba registrado y no se aplicó otra vez (200)
 * @param position estado actual de la posición del usuario en ese símbolo
 */
public record ExecutionResponse(String orderId,
                                UUID userId,
                                Side side,
                                String symbol,
                                long quantity,
                                BigDecimal executionPrice,
                                boolean applied,
                                PositionState position) {

    /** Posición después de la operación. {@code quantity = 0} significa que se cerró. */
    public record PositionState(String symbol, long quantity, BigDecimal averagePrice) {
    }
}
