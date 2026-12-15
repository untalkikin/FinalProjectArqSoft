-- Catálogo de acciones (datos de referencia, iguales en todos los entornos). Precios iniciales FICTICIOS:
-- el proyecto no usa cotizaciones reales. Si el proyecto intermedio usa otros símbolos, ajústelos aquí ANTES
-- del primer arranque; una vez aplicada, cualquier cambio va en una migración nueva (V4__...).
INSERT INTO stocks (symbol, name, simulated, current_price, previous_price, open_price, session_date) VALUES
    ('AAPL',  'Apple Inc.',            true, 190.00, 190.00, 190.00, CURRENT_DATE),
    ('MSFT',  'Microsoft Corporation', true, 410.00, 410.00, 410.00, CURRENT_DATE),
    ('GOOGL', 'Alphabet Inc.',         true, 165.00, 165.00, 165.00, CURRENT_DATE),
    ('AMZN',  'Amazon.com Inc.',       true, 180.00, 180.00, 180.00, CURRENT_DATE),
    ('TSLA',  'Tesla Inc.',            true, 220.00, 220.00, 220.00, CURRENT_DATE);
