package com.stockmarket.orderservice.integration;

import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Último {@code sequence} procesado de cada feed consumido por polling (tabla {@code consumer_cursors}). */
@Repository
public class ConsumerCursors {
  private final JdbcTemplate db;

  public ConsumerCursors(JdbcTemplate db) {
    this.db = db;
  }

  public long get(String source) {
    return db
        .query(
            "SELECT last_sequence FROM consumer_cursors WHERE source=?",
            (rs, n) -> rs.getLong(1),
            source)
        .stream()
        .findFirst()
        .orElse(0L);
  }

  public void save(String source, long sequence) {
    var now = Instant.now().atOffset(ZoneOffset.UTC);
    if (db.update(
            "UPDATE consumer_cursors SET last_sequence=?,updated_at=? WHERE source=?",
            sequence,
            now,
            source)
        == 0)
      db.update(
          "INSERT INTO consumer_cursors(source,last_sequence,updated_at) VALUES (?,?,?)",
          source,
          sequence,
          now);
  }
}
