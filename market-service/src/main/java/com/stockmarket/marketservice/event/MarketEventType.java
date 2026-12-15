package com.stockmarket.marketservice.event;

/** Tipos de evento que publica el Market Service. */
public enum MarketEventType {
    /** Cambio de precio. Datos: symbol, currentPrice, previousPrice, timestamp (contrato Market → Order). */
    PRICE_UPDATED,
    /** Se alcanzó un precio objetivo. Datos: alertId, userId, symbol, currentPrice, targetPrice, condition, timestamp
     *  (contrato Market → Alertas / Notification). */
    PRICE_ALERT_TRIGGERED
}
