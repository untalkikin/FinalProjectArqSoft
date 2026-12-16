-- Posiciones abiertas de cada usuario: una fila por (user_id, symbol).
-- El precio promedio de adquisición se recalcula en cada compra; la venta solo reduce la cantidad.
CREATE TABLE positions (
    user_id        UUID          NOT NULL,
    symbol         VARCHAR(10)   NOT NULL,
    quantity       BIGINT        NOT NULL CHECK (quantity >= 0),
    average_price  NUMERIC(19, 4) NOT NULL CHECK (average_price >= 0),
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version        BIGINT        NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id, symbol)
);
