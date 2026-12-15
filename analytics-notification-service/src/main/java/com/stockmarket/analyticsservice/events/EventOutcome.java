package com.stockmarket.analyticsservice.events;

/** Resultado de procesar un evento (se devuelve al productor y se guarda en {@code processed_events}). */
public enum EventOutcome {
    /** Aplicado: operación registrada y/o notificación creada. */
    PROCESSED,
    /** Orden en estado distinto de EXECUTED (PENDING, CANCELLED...): no cuenta ni notifica. */
    IGNORED,
    /** Otro eventId con un orderId ya contabilizado: no se vuelve a sumar ni a notificar. */
    DUPLICATE_ORDER,
    /** Mismo eventId que uno ya procesado: el consumidor lo ignora (sección 4 del enunciado). */
    DUPLICATE_EVENT
}
