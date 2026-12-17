# Contratos de integración — Order Service

Order es el **orquestador** de la compraventa: no guarda dinero ni títulos, los aparta y liquida llamando por HTTP a
Wallet y Portfolio, y recibe precios de Market. Todas las llamadas entre servicios llevan un **token de servicio**
emitido por User Service y el `X-Correlation-ID` de la petición que las originó.

```
Cliente ──JWT usuario──▶ Order ──token servicio──▶ Wallet      (dinero)
                           │  └──token servicio──▶ Portfolio   (títulos)
                           ◀──polling── Market   (GET /internal/v1/market/events)
                           ──polling──▶ Analytics (GET /internal/v1/events)
```

## Identidad

- Usuario: el `userId` sale del claim `user_id` del JWT (nunca del cuerpo ni de `sub`). RS256/JWKS fuera de `local`;
  `iss`, `aud` y expiración obligatorios.
- Servicio: `POST {USER_SERVICE_URL}/api/v1/auth/service-token` con `{"clientId":"order-service","clientSecret":"…"}`.
  Devuelve `{access_token, token_type, expires_in, scope}`; scopes `wallet:write portfolio:write market:events:read`.
  Order lo guarda en memoria, lo renueva 60 s antes de caducar y lo descarta si un servicio responde 401. Un token de
  servicio no tiene `user_id`: no puede crear ni leer órdenes de usuarios (401 `USER_ID_REQUIRED`).

## Cliente → Order

### Crear `POST /api/v1/orders`

Cabeceras: `Authorization: Bearer <token usuario>`, `Idempotency-Key: compra-001`.

```json
{"type":"LIMIT","side":"BUY","symbol":"AAPL","quantity":2,"limitPrice":90}
```

- El símbolo debe existir en Market (Order solo conoce los que ya recibió por el feed): si no, 400 `UNKNOWN_SYMBOL`.
- Precios con 2 decimales como máximo (Wallet trabaja en centavos).
- MARKET: `type: "MARKET"`, sin `limitPrice`; requiere una cotización reciente (503 `QUOTE_UNAVAILABLE`).

Respuesta 201 (200 + `Idempotency-Replayed: true` si se repite la clave con los mismos datos):

```json
{
  "id":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  "userId":"11111111-1111-4111-8111-111111111111",
  "side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":2,
  "limitPrice":90,"reservedAmount":180,
  "status":"PENDING","executionPrice":null,
  "rejectionCode":null,"rejectionMessage":null,
  "createdAt":"2026-12-14T15:00:00Z","updatedAt":"2026-12-14T15:00:00Z"
}
```

| Respuesta | Cuándo |
|---|---|
| 409 `INSUFFICIENT_FUNDS` / `INSUFFICIENT_POSITION` | Wallet o Portfolio rechazaron la reserva. La orden queda `REJECTED` con ese código; repetir la clave repite el 409. |
| 503 `TRADING_DEPENDENCY_UNAVAILABLE` | Wallet/Portfolio no respondieron. Reintentar con **la misma** clave: la reserva es idempotente por `orderId`. Si nadie reintenta, la recuperación automática la anula a los 30 s (`REJECTED`, `RESERVATION_ABORTED`) y libera lo que se hubiera apartado. |
| 409 `ORDER_IN_PROGRESS` | La misma clave se está anulando en este momento. |
| 409 `IDEMPOTENCY_CONFLICT` | Misma clave con datos distintos. |

Consultar: `GET /api/v1/orders/{id}` y `GET /api/v1/orders?limit=50&offset=0`, solo órdenes propias (404 si es ajena).

Cancelar: `POST /api/v1/orders/{id}/cancel`. Devuelve `CANCELLED` tras liberar la reserva; repetir es idempotente.
Una orden `EXECUTED`/`REJECTED` responde 409 `ORDER_NOT_PENDING`. Si Wallet/Portfolio no responden, 503
`CANCELLATION_PENDING`: la orden queda `CANCELLING` y la recuperación termina de liberar.

### Estados

```
RESERVING ──reserva OK──▶ PENDING ──precio alcanzado──▶ EXECUTING ──liquidación OK──▶ EXECUTED
    │                        └──cancelar──▶ CANCELLING ──liberación OK──▶ CANCELLED
    ├──rechazo──▶ REJECTED
    └──sin respuesta 30 s──▶ ABORTING ──liberación OK──▶ REJECTED (RESERVATION_ABORTED)
```

`RESERVING`, `EXECUTING`, `CANCELLING` y `ABORTING` son estados internos de la saga: indican un paso remoto en curso
o pendiente de reintento. `RecoveryJob` (cada 10 s) reintenta hasta 20 veces lo que quedó a medias. Una orden
`EXECUTING` **nunca se cancela**: el precio ya se alcanzó y la liquidación se completa hacia adelante.

## Order → Wallet (`wallet:write`)

`POST {WALLET_URL}/internal/v1/wallet/order-updates`, idempotente por `orderId` + `status`:

| Paso | Cuerpo | Efecto en Wallet |
|---|---|---|
| Reservar (BUY) | `{orderId,userId,side:"BUY",symbol,quantity,status:"PENDING",estimatedAmount}` | Aparta `estimatedAmount` (redondeado hacia arriba a centavos) |
| Liberar (BUY) | `{…,status:"CANCELLED"}` | Devuelve lo apartado |
| Liquidar BUY | `{…,status:"EXECUTED",executionPrice}` | Cobra `quantity × executionPrice` y devuelve el sobrante |
| Liquidar SELL | `{…,side:"SELL",status:"EXECUTED",executionPrice}` | Abona `quantity × executionPrice` |

User Service, al registrar un usuario, abre su cuenta con `PUT /internal/v1/wallet/accounts/{userId}`.

## Order → Portfolio (`portfolio:write`)

| Paso | Petición |
|---|---|
| Reservar (SELL) | `POST /internal/v1/portfolio/reservations` `{orderId,userId,symbol,quantity}` — 201, o 200 si se repite |
| Liberar (SELL) | `POST /internal/v1/portfolio/reservations/{orderId}/release` — 404 `RESERVATION_NOT_FOUND` se trata como "nada que liberar" |
| Liquidar | `POST /internal/v1/portfolio/executions` `{orderId,userId,side,symbol,quantity,executionPrice}` |

Orden de la liquidación, para que el dinero nunca se mueva antes de tiempo:

- BUY: Wallet `EXECUTED` (cobra) → Portfolio `executions` (suma títulos).
- SELL: Portfolio `executions` (consume los títulos reservados) → Wallet `EXECUTED` (abona).

Si el segundo paso falla, la orden queda `EXECUTING` y se reintenta; como ambos pasos son idempotentes por `orderId`,
el primero no se aplica dos veces.

### Errores de Wallet/Portfolio

| Respuesta remota | Order lo trata como |
|---|---|
| 400, 404, 409, 422 con Problem Details | Rechazo definitivo: conserva el `code` remoto (`INSUFFICIENT_FUNDS`…) |
| 401 | Token caducado: se descarta y el siguiente intento pide otro |
| 403, 5xx, sin respuesta (timeout 3 s) | Fallo técnico: resultado desconocido, se reintenta |

## Market → Order

Order consulta cada 2 s `GET {MARKET_URL}/internal/v1/market/events?after={cursor}&limit=200&type=PRICE_UPDATED`
(scope `market:events:read`):

```json
{"events":[{"sequence":42,"eventId":"…","eventType":"PRICE_UPDATED","occurredAt":"2026-12-14T15:00:01Z",
  "data":{"symbol":"AAPL","currentPrice":85.00,"previousPrice":100.00,"timestamp":"…"}}],"nextAfter":42}
```

- El cursor (`consumer_cursors`) se guarda después de procesar cada evento; un reinicio relee y descarta el `eventId` ya
  procesado (al menos una vez + deduplicación).
- Cotizaciones de más de 300 s se saltan (al arrancar por primera vez no se re-ejecuta el historial).
- Cada precio evalúa las órdenes `PENDING` del símbolo: BUY cuando `precio ≤ limitPrice`, SELL cuando `precio ≥ limitPrice`.

Sigue existiendo `POST /internal/v1/quotes` (scope `market:publish`) para empujar una cotización manualmente:

```json
{"eventId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","symbol":"AAPL","currentPrice":85,"timestamp":"2026-12-14T15:00:01Z"}
```

Responde `{"duplicate":false,"ignoredOlderQuote":false,"executed":1}`. Mismo `eventId` con otros datos: 409
`EVENT_ID_CONFLICT`; caducada (>300 s) o adelantada (>30 s): 400 `INVALID_QUOTE_TIME`.

## Order → Analytics / Notification (outbox)

`GET /internal/v1/events?after=0&limit=50` (scope `orders:events:read`):

```json
{
  "sequence":2,"eventId":"cccccccc-cccc-4ccc-8ccc-cccccccccccc","type":"OrderExecuted",
  "timestamp":"2026-12-14T15:00:01.223456Z",
  "data":{"orderId":"…","userId":"…","side":"BUY","symbol":"AAPL","quantity":2,"estimatedAmount":170,
          "status":"EXECUTED","orderType":"LIMIT","limitPrice":90,"executionPrice":85}
}
```

| Tipo | Significado |
|---|---|
| `OrderPending` | LIMIT con la reserva confirmada, esperando precio |
| `OrderExecuted` | Liquidada en Wallet y Portfolio (`executionPrice`) |
| `OrderCancelled` | Cancelada y reserva liberada |
| `OrderRejected` | Rechazada (`rejectionCode`) |

Un evento se escribe en la misma transacción que el cambio de estado y solo lo emite quien hace la transición.
`sequence` crece pero puede tener huecos; cada consumidor guarda su cursor y deduplica por `eventId`.

## Seguridad del despliegue

- No exponer `/internal/**` fuera de la red de los servicios.
- No activar los perfiles `local`/`test` (HS256 y `/dev/tokens`) en un entorno accesible.
- Cada servicio tiene su propia base de datos; Order solo ve la suya (`order_service`).
