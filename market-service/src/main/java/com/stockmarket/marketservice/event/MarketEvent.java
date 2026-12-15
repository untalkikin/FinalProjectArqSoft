package com.stockmarket.marketservice.event;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Sobre común de los eventos (acuerdo del proyecto): identificador único {@code eventId}, tipo, fecha y hora, y los
 * datos de negocio en {@code data}. {@code sequence} es la posición en el feed (creciente, sin huecos de lectura).
 */
public record MarketEvent(long sequence,
                          UUID eventId,
                          String eventType,
                          OffsetDateTime occurredAt,
                          JsonNode data) {
}
