-- Alertas de precio objetivo. Una alerta ACTIVE pasa a TRIGGERED una sola vez (o a CANCELLED por su dueño).
CREATE TABLE price_alerts (
    id                UUID          PRIMARY KEY,
    user_id           UUID          NOT NULL,
    symbol            VARCHAR(10)   NOT NULL REFERENCES stocks (symbol),
    target_price      NUMERIC(19,2) NOT NULL CHECK (target_price > 0),
    trigger_condition VARCHAR(8)    NOT NULL CHECK (trigger_condition IN ('ABOVE', 'BELOW')),
    status            VARCHAR(16)   NOT NULL CHECK (status IN ('ACTIVE', 'TRIGGERED', 'CANCELLED')),
    created_at        TIMESTAMPTZ   NOT NULL,
    triggered_at      TIMESTAMPTZ,
    triggered_price   NUMERIC(19,2),
    cancelled_at      TIMESTAMPTZ,
    version           BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_price_alerts_triggered CHECK (
        (status = 'TRIGGERED') = (triggered_at IS NOT NULL AND triggered_price IS NOT NULL)),
    CONSTRAINT ck_price_alerts_cancelled CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL))
);

-- Evaluación en cada cambio de precio: solo alertas activas del símbolo.
CREATE INDEX ix_price_alerts_active_symbol ON price_alerts (symbol) WHERE status = 'ACTIVE';
CREATE INDEX ix_price_alerts_user ON price_alerts (user_id, created_at DESC);

-- Registro de eventos de dominio (patrón outbox). 'sequence' da el orden de lectura del feed interno;
-- 'event_id' es el identificador único que los consumidores usan para ignorar duplicados.
CREATE TABLE market_events (
    sequence    BIGSERIAL    PRIMARY KEY,
    event_id    UUID         NOT NULL UNIQUE,
    event_type  VARCHAR(40)  NOT NULL,
    occurred_at TIMESTAMPTZ  NOT NULL,
    symbol      VARCHAR(10)  NOT NULL,
    payload     JSONB        NOT NULL
);

CREATE INDEX ix_market_events_type_sequence ON market_events (event_type, sequence);
