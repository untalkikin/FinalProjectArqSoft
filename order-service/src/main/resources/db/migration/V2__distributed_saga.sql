-- Integración real con Wallet y Portfolio (sin simuladores locales).
--
-- 1. La orden registra el estado de la saga que Order coordina con los otros servicios:
--    RESERVING → PENDING → EXECUTING → EXECUTED, PENDING → CANCELLING → CANCELLED,
--    RESERVING → REJECTED | ABORTING → REJECTED. Los estados transitorios se reintentan solos (RecoveryJob).
-- 2. Las restricciones CHECK de V1 no tienen nombre (no se pueden modificar de forma portable entre PostgreSQL y
--    H2), así que la tabla se recrea copiando los datos.
CREATE TABLE orders_v2 (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  side VARCHAR(4) NOT NULL CHECK (side IN ('BUY', 'SELL')),
  order_type VARCHAR(6) NOT NULL CHECK (order_type IN ('LIMIT', 'MARKET')),
  symbol VARCHAR(10) NOT NULL,
  quantity INTEGER NOT NULL CHECK (quantity > 0),
  limit_price NUMERIC(24,6),
  -- MARKET: precio de la cotización con el que se reservó y se ejecuta.
  quoted_price NUMERIC(24,6),
  reserved_amount NUMERIC(24,6) NOT NULL CHECK (reserved_amount >= 0),
  status VARCHAR(10) NOT NULL CHECK (status IN
    ('RESERVING','PENDING','EXECUTING','EXECUTED','CANCELLING','CANCELLED','ABORTING','REJECTED')),
  execution_price NUMERIC(24,6),
  rejection_code VARCHAR(64),
  rejection_message VARCHAR(300),
  -- Reintentos de la saga y último error técnico (observabilidad).
  attempts INTEGER NOT NULL DEFAULT 0,
  last_error VARCHAR(300),
  created_at TIMESTAMP WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
  UNIQUE(user_id, idempotency_key),
  CHECK ((order_type = 'LIMIT' AND limit_price > 0) OR (order_type = 'MARKET' AND limit_price IS NULL)),
  CHECK ((status IN ('EXECUTING','EXECUTED') AND execution_price > 0)
      OR (status NOT IN ('EXECUTING','EXECUTED') AND execution_price IS NULL)),
  CHECK ((status = 'REJECTED' AND rejection_code IS NOT NULL) OR (status <> 'REJECTED'))
);

INSERT INTO orders_v2 (id, user_id, idempotency_key, side, order_type, symbol, quantity, limit_price,
                       reserved_amount, status, execution_price, created_at, updated_at)
SELECT id, user_id, idempotency_key, side, order_type, symbol, quantity, limit_price,
       reserved_amount, status, execution_price, created_at, updated_at
FROM orders;

DROP TABLE orders;
ALTER TABLE orders_v2 RENAME TO orders;
CREATE INDEX orders_user_created ON orders(user_id, created_at);
CREATE INDEX orders_status_symbol ON orders(status, symbol);
CREATE INDEX orders_status_updated ON orders(status, updated_at);

-- Los simuladores locales de Wallet y Portfolio ya no existen: ahora se usan los servicios reales.
DROP TABLE demo_movements;
DROP TABLE demo_positions;
DROP TABLE demo_wallets;

-- Cursor de cada feed que Order consume por polling (p. ej. PRICE_UPDATED de Market).
CREATE TABLE consumer_cursors (
  source VARCHAR(64) PRIMARY KEY,
  last_sequence BIGINT NOT NULL,
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
