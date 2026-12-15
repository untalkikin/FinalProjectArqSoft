package com.stockmarket.marketservice.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registro de eventos (outbox) en la tabla {@code market_events}. Se escribe en la MISMA transacción que el cambio de
 * precio o de alerta: si la operación falla, no queda evento; si el evento existe, la operación se confirmó.
 */
@Repository
public class MarketEventStore {

    private static final Logger log = LoggerFactory.getLogger(MarketEventStore.class);

    /**
     * Clave del bloqueo consultivo de transacción que serializa las escrituras de eventos. Así el orden de
     * {@code sequence} coincide con el orden de confirmación y un lector que pide "después de N" no se salta
     * eventos de transacciones más lentas.
     */
    static final long APPEND_LOCK_KEY = 7_420_001L;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public MarketEventStore(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(MarketEventType type, String symbol, OffsetDateTime occurredAt, Map<String, Object> data) {
        UUID eventId = UUID.randomUUID();
        String payload;
        try {
            payload = mapper.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar el evento " + type, e);
        }
        jdbc.execute("SELECT pg_advisory_xact_lock(" + APPEND_LOCK_KEY + ")");
        jdbc.update("INSERT INTO market_events (event_id, event_type, occurred_at, symbol, payload) "
                        + "VALUES (?, ?, ?, ?, CAST(? AS jsonb))",
                eventId, type.name(), occurredAt, symbol, payload);
        log.info("Evento {} {} {} {}", type, eventId, symbol, payload);
        return eventId;
    }

    @Transactional(readOnly = true)
    public List<MarketEvent> readAfter(long afterSequence, int limit, MarketEventType type) {
        String sql = "SELECT sequence, event_id, event_type, occurred_at, payload::text AS payload FROM market_events "
                + "WHERE sequence > ?" + (type != null ? " AND event_type = ?" : "")
                + " ORDER BY sequence LIMIT ?";
        Object[] args = type != null
                ? new Object[] {afterSequence, type.name(), limit}
                : new Object[] {afterSequence, limit};
        return jdbc.query(sql, (rs, rowNum) -> new MarketEvent(
                rs.getLong("sequence"),
                rs.getObject("event_id", UUID.class),
                rs.getString("event_type"),
                rs.getObject("occurred_at", OffsetDateTime.class),
                parse(rs.getString("payload"))), args);
    }

    private JsonNode parse(String payload) {
        try {
            return mapper.readTree(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Evento con payload inválido", e);
        }
    }
}
