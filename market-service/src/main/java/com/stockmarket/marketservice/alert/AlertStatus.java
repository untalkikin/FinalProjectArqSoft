package com.stockmarket.marketservice.alert;

/** Ciclo de vida: ACTIVE → TRIGGERED (una sola vez) o ACTIVE → CANCELLED (por su dueño). */
public enum AlertStatus {
    ACTIVE,
    TRIGGERED,
    CANCELLED
}
