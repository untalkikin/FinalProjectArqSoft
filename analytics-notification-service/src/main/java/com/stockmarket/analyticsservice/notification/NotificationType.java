package com.stockmarket.analyticsservice.notification;

/** Tipos de notificación que genera el servicio. */
public enum NotificationType {
    /** Una orden del usuario pasó a EXECUTED (evento de Order). */
    ORDER_EXECUTED,
    /** El precio de una acción alcanzó el objetivo de una alerta del usuario (evento de Market). */
    PRICE_ALERT
}
