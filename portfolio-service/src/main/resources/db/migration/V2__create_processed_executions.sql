-- Ejecuciones de órdenes ya aplicadas al portafolio (contrato Order → Portfolio).
-- La clave primaria order_id hace idempotente el registro: si Order reenvía la misma ejecución (reintento o evento
-- duplicado), el INSERT ... ON CONFLICT DO NOTHING no inserta nada y la posición no se modifica dos veces.
-- Se inserta en la MISMA transacción que el cambio de la posición: o se guardan las dos cosas o ninguna.
CREATE TABLE processed_executions (
    order_id         VARCHAR(64)    PRIMARY KEY,
    user_id          UUID           NOT NULL,
    side             VARCHAR(4)     NOT NULL CHECK (side IN ('BUY', 'SELL')),
    symbol           VARCHAR(10)    NOT NULL,
    quantity         BIGINT         NOT NULL CHECK (quantity > 0),
    execution_price  NUMERIC(19, 4) NOT NULL CHECK (execution_price > 0),
    processed_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX idx_processed_executions_user ON processed_executions (user_id, processed_at);
