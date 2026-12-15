-- Market Service: catálogo de acciones y su cotización simulada actual.
-- Los precios usan 2 decimales. open_price es el primer precio de la sesión (día en MARKET_SESSION_ZONE) y sirve
-- de referencia para la variación porcentual. previous_price es el precio anterior al último cambio.
CREATE TABLE stocks (
    symbol         VARCHAR(10)   PRIMARY KEY CHECK (symbol = upper(symbol) AND length(btrim(symbol)) > 0),
    name           VARCHAR(100)  NOT NULL CHECK (length(btrim(name)) > 0),
    simulated      BOOLEAN       NOT NULL DEFAULT true,
    current_price  NUMERIC(19,2) NOT NULL CHECK (current_price > 0),
    previous_price NUMERIC(19,2) NOT NULL CHECK (previous_price > 0),
    open_price     NUMERIC(19,2) NOT NULL CHECK (open_price > 0),
    session_date   DATE          NOT NULL,
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now()
);
