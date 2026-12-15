package com.stockmarket.analyticsservice.events;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Entrada de eventos de Order y Market (ruta interna, token de servicio con scope {@code events:publish}).
 * Si el equipo conecta el bus de eventos del proyecto intermedio, su listener solo tiene que llamar a
 * {@link EventProcessingService#process(EventEnvelope)}: la lógica y la deduplicación no cambian.
 */
@RestController
public class EventsController {

    private final EventProcessingService service;

    public EventsController(EventProcessingService service) {
        this.service = service;
    }

    /** 202 si el evento es nuevo (aplicado o ignorado por su estado); 200 si el eventId ya se había procesado. */
    @PostMapping(path = "/internal/v1/events", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EventAck> receive(@RequestBody EventEnvelope envelope) {
        EventAck ack = service.process(envelope);
        HttpStatus status = ack.outcome() == EventOutcome.DUPLICATE_EVENT ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(ack);
    }
}
