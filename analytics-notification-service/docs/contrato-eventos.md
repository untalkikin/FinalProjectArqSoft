# Contrato de eventos — Analytics & Notification Service

Eventos que **consume** este módulo. Siguen la sección 4 del enunciado: cada evento lleva un identificador único
(`eventId`), su tipo, la fecha y hora y los datos de negocio. Los nombres de campo del `payload` son exactamente los
de la tabla de contratos mínimos.

## Sobre común

```json
{
  "eventId": "evt-7f3c",                 // único por evento; máx. 100 caracteres
  "eventType": "ORDER_EXECUTED",         // ver tabla
  "occurredAt": "2026-12-12T16:30:00Z",  // ISO-8601 con zona
  "payload": { ... }
}
```

| `eventType` | Productor | Contrato (`payload`) | Efecto |
|---|---|---|---|
| `ORDER_EXECUTED` | Order Service (Estudiante 3) | Order → Analytics/Notification: `orderId, userId, symbol, side, quantity, executionPrice, status` | Si `status = EXECUTED`: suma al resumen y notifica al usuario |
| `ORDER_STATUS_CHANGED` | Order Service | Igual que el anterior | Igual: solo `EXECUTED` tiene efecto; `PENDING`/`CANCELLED` se ignoran |
| `PRICE_ALERT_TRIGGERED` | Market Service (Estudiante 2) | Market → Alertas: `symbol, currentPrice, targetPrice, userId` | Notifica al usuario |

Campos y reglas:

- `userId`: UUID interno del usuario (claim `user_id` del contrato de identidad de user-service).
- `side`: `BUY` o `SELL`. `quantity`: entero > 0. `executionPrice`: número > 0 (obligatorio si `status = EXECUTED`).
- `executedAt` (opcional): si falta, la operación se fecha con `occurredAt`.
- Campos adicionales se ignoran (el productor puede añadir datos sin romper al consumidor).

## Transporte

**Principal: consulta (polling) de los feeds de los productores** (`integration/EventFeedPoller`, cada 3 s), con un
token de servicio del cliente `analytics-service` (scopes `orders:events:read market:events:read`):

| Feed | Se lee | Se traduce a |
|---|---|---|
| Order `GET /internal/v1/events?after&limit` | solo `type = OrderExecuted` (Pending/Cancelled/Rejected se saltan) | `eventType = ORDER_EXECUTED`, `data` → `payload`, `timestamp` → `occurredAt` |
| Market `GET /internal/v1/market/events?after&limit&type=PRICE_ALERT_TRIGGERED` | `PRICE_ALERT_TRIGGERED` | mismo tipo, `data` → `payload` |

Cada feed guarda su cursor (`sequence`) en `consumer_cursors` **después** de procesar cada evento; si Analytics se cae,
relee y `processed_events` descarta los `eventId` ya aplicados. Un evento que no cumple el contrato se registra como
aviso y se salta (no bloquea el feed); si falla la base de datos, la ronda se corta sin avanzar el cursor.

**Alternativa: `POST /internal/v1/events`** con un token de servicio que tenga el scope `events:publish`, para que un
productor empuje un evento con este mismo sobre. Ambas vías llaman a `EventProcessingService.process(...)`: la
validación y la deduplicación son las mismas.

## Garantías del consumidor

| Situación | Respuesta | Efecto |
|---|---|---|
| Evento nuevo y válido | `202` `PROCESSED` | Operación guardada + notificación, en una transacción |
| Orden no ejecutada | `202` `IGNORED` | Solo se registra el `eventId` |
| Mismo `eventId` otra vez | `200` `DUPLICATE_EVENT` | Ninguno (**escenario "Evento duplicado"**) |
| Otro `eventId` con un `orderId` ya ejecutado | `202` `DUPLICATE_ORDER` | Ninguno: la orden cuenta una sola vez |
| Contrato no cumplido | `400` `VALIDATION_ERROR` con la lista `errors` | Ninguno |
| Sin token / token de usuario | `401` / `403` | Ninguno (**escenario "Usuario sin permiso"**) |
| Base de datos caída a mitad | `503` `PROCESSING_FAILED` | Se revierte todo; reintentar con el mismo `eventId` (**escenario "Servicio externo no disponible"**) |

Dos entregas simultáneas del mismo evento: PostgreSQL bloquea la segunda inserción del `eventId` hasta que la
primera confirma; la segunda termina como `DUPLICATE_EVENT` (probado en `EventsApiTest`).

## Ejemplos

```json
{"eventId":"evt-1","eventType":"ORDER_EXECUTED","occurredAt":"2026-12-12T16:30:00Z",
 "payload":{"orderId":"ord-1001","userId":"11111111-1111-4111-8111-111111111111","symbol":"AAPL",
            "side":"BUY","quantity":10,"executionPrice":230.50,"status":"EXECUTED"}}
```

```json
{"eventId":"evt-2","eventType":"PRICE_ALERT_TRIGGERED","occurredAt":"2026-12-12T16:31:00Z",
 "payload":{"symbol":"TSLA","currentPrice":351.10,"targetPrice":350.00,
            "userId":"11111111-1111-4111-8111-111111111111"}}
```
