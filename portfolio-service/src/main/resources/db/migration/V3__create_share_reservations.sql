-- Reservas de acciones para órdenes de VENTA pendientes (contrato Order → Portfolio).
-- Igual que Wallet aparta dinero para una compra, Portfolio aparta títulos para una venta: así dos ventas pendientes
-- nunca comprometen las mismas acciones. Disponible para vender = quantity - reserved_quantity.
ALTER TABLE positions ADD COLUMN reserved_quantity BIGINT NOT NULL DEFAULT 0;
ALTER TABLE positions ADD CONSTRAINT positions_reserved_quantity_ck
    CHECK (reserved_quantity >= 0 AND reserved_quantity <= quantity);

-- Una reserva por orden (idempotencia por order_id). Máquina de estados: ACTIVE -> RELEASED | SETTLED.
CREATE TABLE share_reservations (
    order_id    VARCHAR(64)  PRIMARY KEY,
    user_id     UUID         NOT NULL,
    symbol      VARCHAR(10)  NOT NULL,
    quantity    BIGINT       NOT NULL CHECK (quantity > 0),
    status      VARCHAR(10)  NOT NULL CHECK (status IN ('ACTIVE', 'RELEASED', 'SETTLED')),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_share_reservations_user ON share_reservations (user_id, status);
