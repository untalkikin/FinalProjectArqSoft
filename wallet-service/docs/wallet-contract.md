# Contrato del Wallet Service (v0.1.0)

Documento para **Order** (estudiante 3), **Portfolio** (estudiante 5) y **Analytics/Notification** (estudiante 6).
Usa las mismas marcas que los contratos de User y Market:

- **[IMPLEMENTADO]**: así funciona hoy y está cubierto por pruebas.
- **[PROPUESTA]**: Wallet ya lo soporta, pero el equipo no lo ha confirmado.
- **[PENDIENTE]**: lo debe acordar el equipo.

## 1. Resumen para Order

Wallet separa el dinero en **disponible** y **reservado**. Order le avisa a Wallet cada vez que una orden cambia de
estado. Las reglas son pocas:

| Lo que pasa en Order | Lo que hace Wallet |
|---|---|
| Se registra una **compra limitada** (`PENDING`) | Reserva `estimatedAmount`. Si no alcanza → **409 `INSUFFICIENT_FUNDS`** y Order debe rechazar la orden |
| La compra se **cancela** o se **rechaza** | Libera la reserva: el dinero vuelve a disponible |
| La compra se **ejecuta** | Cobra `quantity × executionPrice` desde lo reservado y devuelve el sobrante |
| Una **compra de mercado** se ejecuta (sin reserva previa) | Cargo directo desde el disponible |
| Una **venta** se ejecuta | Abona `quantity × executionPrice` |
| Una venta queda `PENDING` | Nada (lo que se aparta son títulos, y eso es de Portfolio) |

**Todas las llamadas son idempotentes por `orderId`.** Si Order no recibe respuesta (timeout), puede reintentar la
misma llamada sin miedo: Wallet devuelve el resultado original con la cabecera `Idempotent-Replayed: true` y no
registra otro movimiento.

**Regla para Order ante un fallo de Wallet** (escenario "servicio externo no disponible"): si Wallet no responde o
devuelve 503, la orden **no** se confirma como PENDING. Order informa el error al cliente o reintenta con el mismo
`orderId`. Wallet nunca deja una operación a medias: cada llamada es una transacción completa.

## 2. Matriz de contratos

| Interacción | Mecanismo | Datos | Estado |
|---|---|---|---|
| Order → Wallet (cambio de estado de una orden) | REST `POST /internal/v1/wallet/order-updates` | `orderId, userId, side, symbol, quantity, estimatedAmount, status` (+ `executionPrice` al ejecutarse) | [IMPLEMENTADO]. Mecanismo REST [PROPUESTA] |
| Order → Wallet (operaciones explícitas) | REST `reservations`, `release`, `settle`, `debits`, `credits` | Ver §4 | [IMPLEMENTADO], alternativa a la anterior |
| Usuario → Wallet | REST `GET /api/v1/wallet/me` y `/me/movements` | `available`, `reserved`, `total`, movimientos | [IMPLEMENTADO] |
| Wallet → Analytics / Notification | Feed `GET /internal/v1/wallet/events` | `FUNDS_RESERVED`, `FUNDS_RELEASED`, `FUNDS_SETTLED`, `FUNDS_DEBITED`, `FUNDS_CREDITED`, `WALLET_OPENED` | [IMPLEMENTADO]. Consumo [PROPUESTA] |
| Alta de cartera | REST `PUT /internal/v1/wallet/accounts/{userId}` (idempotente, $100,000 iniciales) | `userId` | [IMPLEMENTADO]. Quién la llama [PENDIENTE] |

## 3. Opción recomendada: un solo endpoint con el estado de la orden

```
POST /internal/v1/wallet/order-updates
Authorization: Bearer <token de servicio con scope wallet:write>
Content-Type: application/json
X-Correlation-ID: <opcional, se propaga a los logs y al historial>
```

```json
{ "orderId": "8f2c…", "userId": "11111111-1111-4111-8111-111111111111", "side": "BUY", "symbol": "AAPL",
  "quantity": 10, "estimatedAmount": 1050.00, "status": "PENDING" }
```

Al ejecutarse, el mismo cuerpo con `"status": "EXECUTED"` y `"executionPrice": 104.00`.

La respuesta trae `action` (`RESERVE`, `RELEASE`, `SETTLE`, `DEBIT`, `CREDIT` o `NONE`) y el estado de la cartera.

**Por qué se recomienda:** Order solo tiene que mandar la orden con los campos que ya acordamos en el PDF cada vez que
cambie de estado. Si después se decide usar eventos en lugar de REST, Wallet consume ese mismo cuerpo desde el
evento y las reglas no cambian.

## 4. Operaciones explícitas (equivalentes)

| Método y ruta | Cuerpo | Respuestas |
|---|---|---|
| `POST /internal/v1/wallet/reservations` | `{orderId, userId, symbol, quantity, estimatedAmount}` | 201 · 200 (repetida) · 400 · 404 `WALLET_NOT_FOUND` · 409 `INSUFFICIENT_FUNDS` / `IDEMPOTENCY_CONFLICT` / `ORDER_ALREADY_EXECUTED` |
| `GET /internal/v1/wallet/reservations/{orderId}` | — | 200 · 404 `RESERVATION_NOT_FOUND` |
| `POST /internal/v1/wallet/reservations/{orderId}/release` | — | 200 (también si ya estaba liberada) · 404 · 409 `RESERVATION_NOT_ACTIVE` (ya se cobró) |
| `POST /internal/v1/wallet/reservations/{orderId}/settle` | `{executionPrice, quantity?}` | 200 · 400 `QUANTITY_MISMATCH` · 404 · 409 `RESERVATION_NOT_ACTIVE` / `SETTLEMENT_EXCEEDS_RESERVATION` / `IDEMPOTENCY_CONFLICT` |
| `POST /internal/v1/wallet/debits` | `{orderId, userId, amount}` | 201 · 200 · 404 · 409 `INSUFFICIENT_FUNDS` / `RESERVATION_EXISTS` / `IDEMPOTENCY_CONFLICT` |
| `POST /internal/v1/wallet/credits` | `{orderId, userId, amount}` | 201 · 200 · 404 · 409 `IDEMPOTENCY_CONFLICT` |

**Estados de la reserva:** `ACTIVE → RELEASED` o `ACTIVE → SETTLED`. Nunca regresa ni cambia de un final a otro.

**Importes:** números con hasta 2 decimales. Internamente se guardan en centavos para evitar errores de redondeo.

## 5. Feed de eventos [IMPLEMENTADO]

Mismo sobre y misma forma de lectura que el feed del Market Service:

```
GET /internal/v1/wallet/events?after=<último sequence>&limit=100[&type=FUNDS_SETTLED]
Authorization: Bearer <token de servicio con scope wallet:events:read>
→ 200 { "events": [ { "sequence", "eventId", "eventType", "occurredAt", "data": { … } } ], "nextAfter": N }
```

`FUNDS_SETTLED.data`: `{ orderId, userId, symbol, quantity, executionPrice, amount, released, timestamp }`.

Los eventos se escriben en la misma transacción que el cambio de saldo (outbox): no hay evento sin movimiento ni
movimiento sin evento. El consumidor debe ignorar un `eventId` ya procesado (PDF §4).

## 6. Seguridad

| Ruta | Quién |
|---|---|
| `/api/v1/wallet/me/**` | JWT de usuario con `user_id` (o `sub` UUID). Token de servicio → 403 `USER_ID_REQUIRED` |
| `/api/v1/wallet/accounts/{userId}/**` | El propio usuario o rol `ADMIN` (claim `roles`) |
| `/internal/v1/wallet/**` (escritura) | Scope `wallet:write` |
| `GET /internal/v1/wallet/reservations/{orderId}` | Scope `wallet:read` o `wallet:write` |
| `/internal/v1/wallet/events` | Scope `wallet:events:read` |

La validación del JWT es la misma que en User y Market: `iss` exacto, `aud`, `exp`, firma HS256 solo en `local` y
RS256 con JWKS en integración. **[PENDIENTE]** Emisión de los tokens de servicio con `wallet:write` para Order.

## 7. Errores

RFC 9457 (`application/problem+json`) con `code`, igual que User y Market. `INSUFFICIENT_FUNDS` agrega `available` y
`required`; `VALIDATION_ERROR` agrega `errors` con el campo y el mensaje. `SERVICE_UNAVAILABLE` (503) significa que la
base de Wallet falló y **no se confirmó nada**.
