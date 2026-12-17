-- Cursor de cada feed consumido por consulta (Order /internal/v1/events, Market /internal/v1/market/events).
-- La deduplicación sigue siendo processed_events por eventId: releer una página es seguro.
CREATE TABLE consumer_cursors (
    source        VARCHAR(64) PRIMARY KEY,
    last_sequence BIGINT      NOT NULL CHECK (last_sequence >= 0),
    updated_at    TIMESTAMPTZ NOT NULL
);
