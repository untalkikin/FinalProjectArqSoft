# Order Service — Estudiante 3

Órdenes **LIMIT** y **MARKET** de compra/venta y cancelación. Java 21, Spring Boot 3.5.6, JDBC, Flyway, PostgreSQL
propio (`order_service`). Orquesta la compraventa con los servicios reales: **Wallet** aparta y cobra el dinero,
**Portfolio** aparta y mueve los títulos, **Market** entrega los precios. No hay simuladores en el código de producción.

## Alcance

- BUY se ejecuta cuando `precio ≤ limitPrice`; SELL cuando `precio ≥ limitPrice`. MARKET usa la cotización reciente.
- Crear una orden **reserva** antes de aceptarla: dinero en Wallet (BUY) o títulos en Portfolio (SELL). Sin saldo o sin
  títulos: 409 y la orden queda `REJECTED`.
- Al ejecutarse, Order liquida en Wallet y Portfolio; cancelar libera la reserva una sola vez.
- Idempotencia al crear por `(user_id, Idempotency-Key)` y en todos los comandos remotos por `orderId`.
- Fallos de red: estados intermedios (`RESERVING`, `EXECUTING`, `CANCELLING`, `ABORTING`) y recuperación automática.
  Ver [decisión arquitectónica](docs/architecture.md) y [contratos](docs/contracts.md).
- Eventos `OrderPending/Executed/Cancelled/Rejected` en un outbox consultable por Analytics.

## Ejecutar

La forma recomendada es levantar **todo el sistema** desde la raíz del repositorio (`docker compose up --build`): ver
el [README raíz](../README.md). Order no puede operar solo, porque necesita a User, Wallet, Portfolio y Market.

Para desarrollar Order desde el IDE con el resto de servicios ya arriba en `localhost`:

```bash
docker compose up -d order-db                          # PostgreSQL de Order en localhost:5437
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run    # API en http://127.0.0.1:8083
```

PowerShell:

```powershell
docker compose up -d order-db
$env:SPRING_PROFILES_ACTIVE = "local"; .\mvnw.cmd spring-boot:run
```

El perfil `local` usa HS256 con el secreto **ficticio** compartido con los demás servicios en `local`, el secreto de
cliente `local-order-service-secret` y las URLs `localhost:8081/8082/8084/8085`. Expone `POST /dev/tokens` para
generar tokens sintéticos: **no** activarlo en un entorno accesible.

## Endpoints

| Método y ruta | Función / permiso |
|---|---|
| `POST /api/v1/orders` | Crear LIMIT o MARKET; `Idempotency-Key` obligatorio; JWT de usuario |
| `GET /api/v1/orders?limit=50&offset=0` | Listar solo órdenes propias; máximo 100 por página |
| `GET /api/v1/orders/{id}` | Consultar orden propia (404 si es ajena) |
| `POST /api/v1/orders/{id}/cancel` | Cancelar pendiente; repetir es idempotente |
| `POST /internal/v1/quotes` | Empujar una cotización; scope `market:publish` |
| `GET /internal/v1/events?after=0&limit=50` | Outbox; scope `orders:events:read` |
| `POST /dev/tokens?userId=…&scope=…` | **Solo local/test**, token sintético |

## Validaciones y errores

- Símbolo: debe existir en Market (Order aprende el catálogo del feed de precios). Si no: 400 `UNKNOWN_SYMBOL`.
- Cantidad: entero 1–1 000 000. Precio: positivo, máximo 2 decimales.
- LIMIT exige `limitPrice`; MARKET lo prohíbe (400 `INVALID_LIMIT_PRICE`).
- 401 token inválido o sin `user_id`; 403 scope insuficiente; 404 orden inexistente/ajena; 409 saldo/títulos
  insuficientes, conflicto de clave o estado; 503 Wallet/Portfolio/cotización no disponibles.
- Errores en Problem Details (RFC 9457) con `code`; no exponen SQL ni secretos.

## Configuración

| Variable | Uso | `local` |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Base exclusiva de Order | `localhost:5437/order_service` |
| `JWT_JWK_SET_URI` | JWKS del User Service (RS256) | — (HS256) |
| `JWT_ISSUER`, `JWT_AUDIENCES` | Deben coincidir con User Service | `stockmarket-local`, `stockmarket` |
| `USER_SERVICE_URL` | Emisor de tokens de servicio | `http://localhost:8081` |
| `ORDER_SERVICE_CLIENT_ID`, `ORDER_SERVICE_CLIENT_SECRET` | Credenciales de cliente de Order | `order-service`, `local-order-service-secret` |
| `WALLET_URL`, `PORTFOLIO_URL`, `MARKET_URL` | Servicios integrados | `:8085`, `:8084`, `:8082` |
| `MARKET_POLL_INTERVAL_MS` | Frecuencia de lectura del feed de Market | 2000 |
| `SAGA_RESERVATION_TIMEOUT_SECONDS` | Tras cuánto se anula una reserva sin respuesta | 30 |

Sin `USER_SERVICE_URL`, `ORDER_SERVICE_CLIENT_SECRET`, `WALLET_URL`, `PORTFOLIO_URL` o `MARKET_URL` el servicio **no
arranca** y dice qué falta. Plantilla en [.env.example](.env.example).

## Logs

Cada petición recibida y cada llamada a otro servicio queda en consola con su correlation id:

```
INFO [cid:3f9a1c2b7d10] 1 --- [order-service] [nio-8083-exec-7] http : HTTP OUT [user-service] POST http://user-service:8081/api/v1/auth/service-token -> 200 (12 ms)
INFO [cid:3f9a1c2b7d10] 1 --- [order-service] [nio-8083-exec-7] http : HTTP OUT [wallet] POST http://wallet-service:8085/internal/v1/wallet/order-updates -> 201 (9 ms)
INFO [cid:3f9a1c2b7d10] 1 --- [order-service] [nio-8083-exec-7] http : HTTP IN  POST /api/v1/orders -> 201 (48 ms)
```

## Pruebas

```bash
./mvnw verify
```

- `OrderSagaTest`: estados, idempotencia, compensación, recuperación y concurrencia, con un doble de
  Wallet/Portfolio **solo de pruebas** (`FakeTradingGateway`).
- `HttpTradingGatewayTest`: contratos HTTP reales con User/Wallet/Portfolio contra un servidor HTTP simulado (cuerpos,
  orden de llamadas, token en caché, 401/409/503, sin respuesta).
- `MarketQuotePollerTest`: feed de Market, cursor, paginación, cotizaciones viejas y redelivery.
- `OrderApiTest`, `JwtValidationTest`: seguridad, propiedad, validación y cabeceras.

Usan H2 en modo PostgreSQL para no requerir Docker. La prueba con todos los servicios reales es
`scripts/e2e.py` en la raíz del repositorio.
