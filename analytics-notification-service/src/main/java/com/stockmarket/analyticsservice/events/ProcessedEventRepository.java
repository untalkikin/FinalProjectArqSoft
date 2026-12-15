package com.stockmarket.analyticsservice.events;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Registro de eventos ya procesados (deduplicación por {@code eventId}). */
@Repository
public class ProcessedEventRepository {

    private final JdbcTemplate jdbc;

    public ProcessedEventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserta el evento si no existe. Devuelve {@code false} si el {@code eventId} ya estaba. Con dos peticiones
     * simultáneas del mismo evento, PostgreSQL hace esperar a la segunda hasta que la primera confirme y entonces
     * no inserta nada: solo una de las dos aplica el evento.
     */
    public boolean insertIfAbsent(String eventId, EventType type, Instant occurredAt) {
        int rows = jdbc.update("""
                INSERT INTO processed_events (event_id, event_type, outcome, occurred_at)
                VALUES (?, ?, 'PROCESSED', ?)
                ON CONFLICT (event_id) DO NOTHING
                """, eventId, type.name(), Timestamp.from(occurredAt));
        return rows == 1;
    }

    public void updateOutcome(String eventId, EventOutcome outcome) {
        jdbc.update("UPDATE processed_events SET outcome = ? WHERE event_id = ?", outcome.name(), eventId);
    }

    public Optional<EventOutcome> findOutcome(String eventId) {
        return jdbc.query("SELECT outcome FROM processed_events WHERE event_id = ?",
                (rs, n) -> EventOutcome.valueOf(rs.getString(1)), eventId).stream().findFirst();
    }
}
