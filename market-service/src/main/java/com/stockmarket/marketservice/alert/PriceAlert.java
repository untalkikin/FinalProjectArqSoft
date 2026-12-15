package com.stockmarket.marketservice.alert;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Alerta de precio objetivo de un usuario (tabla {@code price_alerts}). */
@Entity
@Table(name = "price_alerts")
public class PriceAlert {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "symbol", nullable = false, updatable = false, length = 10)
    private String symbol;

    @Column(name = "target_price", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal targetPrice;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_condition", nullable = false, updatable = false, length = 8)
    private AlertCondition condition;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private AlertStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "triggered_at")
    private OffsetDateTime triggeredAt;

    @Column(name = "triggered_price", precision = 19, scale = 2)
    private BigDecimal triggeredPrice;

    @Column(name = "cancelled_at")
    private OffsetDateTime cancelledAt;

    /** Red de seguridad (null = alerta nueva para Spring Data): si dos transacciones modificaran la misma alerta, la segunda falla en vez de pisarla. */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PriceAlert() {
        // requerido por JPA
    }

    public PriceAlert(UUID userId, String symbol, BigDecimal targetPrice, AlertCondition condition,
                      OffsetDateTime now) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.symbol = symbol;
        this.targetPrice = targetPrice;
        this.condition = condition;
        this.status = AlertStatus.ACTIVE;
        this.createdAt = now;
    }

    /** @return {@code true} si la alerta estaba activa, su condición se cumple con {@code price} y se disparó ahora. */
    public boolean triggerIfMet(BigDecimal price, OffsetDateTime now) {
        if (status != AlertStatus.ACTIVE || !condition.isMet(targetPrice, price)) {
            return false;
        }
        status = AlertStatus.TRIGGERED;
        triggeredAt = now;
        triggeredPrice = price;
        return true;
    }

    public void cancel(OffsetDateTime now) {
        if (status != AlertStatus.ACTIVE) {
            throw new IllegalStateException("Solo se puede cancelar una alerta activa");
        }
        status = AlertStatus.CANCELLED;
        cancelledAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSymbol() {
        return symbol;
    }

    public BigDecimal getTargetPrice() {
        return targetPrice;
    }

    public AlertCondition getCondition() {
        return condition;
    }

    public AlertStatus getStatus() {
        return status;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getTriggeredAt() {
        return triggeredAt;
    }

    public BigDecimal getTriggeredPrice() {
        return triggeredPrice;
    }

    public OffsetDateTime getCancelledAt() {
        return cancelledAt;
    }
}
