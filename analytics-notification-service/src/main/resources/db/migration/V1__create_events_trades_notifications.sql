-- Eventos ya procesados: garantiza que un eventId repetido no se aplique dos veces (sección 4 del enunciado).
CREATE TABLE processed_events (
    event_id     VARCHAR(100) PRIMARY KEY,
    event_type   VARCHAR(40)  NOT NULL,
    -- PROCESSED: aplicado · IGNORED: orden no ejecutada · DUPLICATE_ORDER: orden ya contabilizada con otro eventId
    outcome      VARCHAR(20)  NOT NULL CHECK (outcome IN ('PROCESSED', 'IGNORED', 'DUPLICATE_ORDER')),
    occurred_at  TIMESTAMPTZ  NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Operaciones ejecutadas recibidas en vivo (contrato Order -> Analytics/Notification).
-- Junto con el CSV histórico son la entrada del MapReduce del resumen.
CREATE TABLE trade_events (
    event_id        VARCHAR(100)   PRIMARY KEY REFERENCES processed_events (event_id),
    order_id        VARCHAR(100)   NOT NULL,
    user_id         UUID           NOT NULL,
    symbol          VARCHAR(15)    NOT NULL,
    side            VARCHAR(4)     NOT NULL CHECK (side IN ('BUY', 'SELL')),
    quantity        BIGINT         NOT NULL CHECK (quantity > 0),
    execution_price NUMERIC(19, 4) NOT NULL CHECK (execution_price > 0),
    executed_at     TIMESTAMPTZ    NOT NULL,
    -- Una orden se contabiliza una sola vez aunque llegue con dos eventId distintos.
    CONSTRAINT trade_events_order_id_uk UNIQUE (order_id)
);
CREATE INDEX trade_events_executed_at_idx ON trade_events (executed_at);

-- Notificaciones para el usuario. Una por evento como máximo.
CREATE TABLE notifications (
    notification_id UUID         PRIMARY KEY,
    user_id         UUID         NOT NULL,
    type            VARCHAR(30)  NOT NULL CHECK (type IN ('ORDER_EXECUTED', 'PRICE_ALERT')),
    title           VARCHAR(120) NOT NULL,
    message         VARCHAR(500) NOT NULL,
    symbol          VARCHAR(15),
    source_event_id VARCHAR(100) NOT NULL UNIQUE REFERENCES processed_events (event_id),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    read_at         TIMESTAMPTZ
);
CREATE INDEX notifications_user_created_idx ON notifications (user_id, created_at DESC);
