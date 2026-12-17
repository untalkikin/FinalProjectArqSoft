package com.stockmarket.portfolioservice.portfolio;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Posición abierta de un usuario en una acción: cantidad y precio promedio de adquisición.
 *
 * <ul>
 *   <li>Una compra recalcula el promedio ponderado ({@link PortfolioCalculator#averagePriceAfterBuy}).</li>
 *   <li>Una venta solo reduce la cantidad: el costo promedio de lo que queda no cambia.</li>
 *   <li>Una venta mayor que la tenencia se rechaza; nunca hay cantidades negativas (también hay un CHECK en la BD).</li>
 * </ul>
 */
@Entity
@Table(name = "positions")
public class Position {

    @EmbeddedId
    private PositionId id;

    @Column(name = "quantity", nullable = false)
    private long quantity;

    @Column(name = "average_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal averagePrice;

    /** Títulos apartados por órdenes de venta pendientes. Disponible para vender = quantity − reservedQuantity. */
    @Column(name = "reserved_quantity", nullable = false)
    private long reservedQuantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    /**
     * Solo para JPA. Las filas nuevas se crean con un {@code INSERT ... ON CONFLICT DO NOTHING} (cantidad 0) antes de
     * bloquearlas, para que dos primeras compras simultáneas del mismo símbolo no choquen en la clave primaria.
     */
    protected Position() {
    }

    /** Aplica una compra ejecutada: suma la cantidad y recalcula el precio promedio ponderado. */
    public void applyBuy(long boughtQuantity, BigDecimal price) {
        this.averagePrice = PortfolioCalculator.averagePriceAfterBuy(quantity, averagePrice, boughtQuantity, price);
        this.quantity = Math.addExact(quantity, boughtQuantity);
    }

    /**
     * Aplica una venta ejecutada SIN reserva previa: resta la cantidad y conserva el promedio. Solo puede vender
     * títulos libres; los apartados para otras órdenes no se tocan.
     *
     * @return {@code false} si no hay suficientes acciones disponibles (no se modifica nada)
     */
    public boolean applySell(long soldQuantity) {
        if (soldQuantity <= 0 || soldQuantity > availableQuantity()) {
            return false;
        }
        this.quantity -= soldQuantity;
        return true;
    }

    /** Aparta títulos para una venta pendiente. @return {@code false} si no hay suficientes disponibles. */
    public boolean reserve(long shares) {
        if (shares <= 0 || shares > availableQuantity()) {
            return false;
        }
        this.reservedQuantity += shares;
        return true;
    }

    /** Devuelve a disponibles los títulos de una venta cancelada. */
    public void releaseReserved(long shares) {
        if (shares <= 0 || shares > reservedQuantity) {
            throw new IllegalStateException("La posición no tiene " + shares + " títulos reservados");
        }
        this.reservedQuantity -= shares;
    }

    /** Ejecuta una venta que tenía títulos reservados: salen de la tenencia y de lo reservado a la vez. */
    public void applyReservedSell(long shares) {
        releaseReserved(shares);
        this.quantity -= shares;
    }

    public long availableQuantity() {
        return quantity - reservedQuantity;
    }

    public long getReservedQuantity() {
        return reservedQuantity;
    }

    public boolean isClosed() {
        return quantity == 0;
    }

    public Holding toHolding() {
        return new Holding(id.getSymbol(), quantity, averagePrice);
    }

    @PrePersist
    void onCreate() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public UUID getUserId() {
        return id.getUserId();
    }

    public String getSymbol() {
        return id.getSymbol();
    }

    public long getQuantity() {
        return quantity;
    }

    public BigDecimal getAveragePrice() {
        return averagePrice;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
