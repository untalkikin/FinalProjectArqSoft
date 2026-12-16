package com.stockmarket.analyticsservice.events;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/** Respuesta a {@code POST /internal/v1/events}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EventAck(String eventId, String eventType, EventOutcome outcome, UUID notificationId) {
}
