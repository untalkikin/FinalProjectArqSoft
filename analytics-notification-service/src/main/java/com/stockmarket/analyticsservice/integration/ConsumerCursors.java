package com.stockmarket.analyticsservice.integration;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Último {@code sequence} procesado de cada feed (tabla {@code consumer_cursors}). */
@Repository
public class ConsumerCursors {

    private final JdbcTemplate jdbc;

    public ConsumerCursors(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long get(String source) {
        return jdbc.query("SELECT last_sequence FROM consumer_cursors WHERE source = ?",
                        (rs, n) -> rs.getLong(1), source)
                .stream().findFirst().orElse(0L);
    }

    public void save(String source, long sequence) {
        jdbc.update("""
                INSERT INTO consumer_cursors (source, last_sequence, updated_at) VALUES (?, ?, ?)
                ON CONFLICT (source) DO UPDATE SET last_sequence = EXCLUDED.last_sequence,
                                                   updated_at = EXCLUDED.updated_at
                """, source, sequence, OffsetDateTime.now(ZoneOffset.UTC));
    }
}
