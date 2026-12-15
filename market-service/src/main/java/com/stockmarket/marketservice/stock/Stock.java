package com.stockmarket.marketservice.stock;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Acción del catálogo con su cotización simulada actual (tabla {@code stocks}). */
@Entity
@Table(name = "stocks")
public class Stock {

    @Id
    @Column(name = "symbol", nullable = false, updatable = false, length = 10)
    private String symbol;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "simulated", nullable = false)
    private boolean simulated;

    @Column(name = "current_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal currentPrice;

    @Column(name = "previous_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal previousPrice;

    @Column(name = "open_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal openPrice;

    @Column(name = "session_date", nullable = false)
    private LocalDate sessionDate;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Stock() {
        // requerido por JPA
    }

    /** Alta de una acción en el catálogo (el catálogo inicial se crea por migración; útil en pruebas). */
    public Stock(String symbol, String name, BigDecimal initialPrice, LocalDate sessionDate, OffsetDateTime now) {
        this.symbol = symbol;
        this.name = name;
        this.simulated = true;
        this.currentPrice = PriceMath.price(initialPrice);
        this.previousPrice = this.currentPrice;
        this.openPrice = this.currentPrice;
        this.sessionDate = sessionDate;
        this.updatedAt = now;
    }

    /**
     * Aplica un nuevo precio. Si cambió el día de la sesión (en {@code zone}), el precio vigente pasa a ser el de
     * apertura del nuevo día antes de aplicar el cambio, de modo que la variación diaria se reinicia.
     */
    public void applyPrice(BigDecimal newPrice, OffsetDateTime now, ZoneId zone) {
        if (newPrice == null || newPrice.signum() <= 0) {
            throw new IllegalArgumentException("El precio debe ser positivo");
        }
        LocalDate today = now.atZoneSameInstant(zone).toLocalDate();
        if (!today.equals(sessionDate)) {
            openPrice = currentPrice;
            sessionDate = today;
        }
        previousPrice = currentPrice;
        currentPrice = PriceMath.price(newPrice);
        updatedAt = now;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getName() {
        return name;
    }

    public boolean isSimulated() {
        return simulated;
    }

    public BigDecimal getCurrentPrice() {
        return currentPrice;
    }

    public BigDecimal getPreviousPrice() {
        return previousPrice;
    }

    public BigDecimal getOpenPrice() {
        return openPrice;
    }

    public LocalDate getSessionDate() {
        return sessionDate;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
