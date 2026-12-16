package com.stockmarket.portfolioservice.portfolio;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** Clave de una posición: un usuario tiene como máximo una fila por símbolo. */
@Embeddable
public class PositionId implements Serializable {

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "symbol", nullable = false, length = 10)
    private String symbol;

    protected PositionId() {
    }

    public PositionId(UUID userId, String symbol) {
        this.userId = userId;
        this.symbol = symbol;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSymbol() {
        return symbol;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PositionId other && userId.equals(other.userId) && symbol.equals(other.symbol);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, symbol);
    }
}
