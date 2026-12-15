# Contratos del Market Service (v0.1.0)

Documento para los responsables de **Order** (estudiante 3), **Portfolio** (estudiante 5) y **Analytics/Notification**
(estudiante 6). Marcas:

- **[IMPLEMENTADO]**: así funciona hoy y está cubierto por pruebas.
- **[PROPUESTA]**: el Market Service ya lo soporta, pero el equipo no lo ha confirmado.
- **[PENDIENTE]**: lo debe acordar el equipo.

## 1. Matriz de contratos

| Interacción | Mecanismo | Datos mínimos acordados (PDF §4) | Dónde | Estado |
|---|---|---|---|---|
| Market → Order (consulta) | REST `GET /api/v1/market/quotes/{symbol}` | `symbol`, `currentPrice`, `timestamp` | Respuesta `Quote` | [IMPLEMENTADO] |
| Market → Order (cambio de precio) | Evento `PRICE_UPDATED` en `GET /internal/v1/market/events` | `symbol`, `currentPrice`, `timestamp` | `data` del evento | [IMPLEMENTADO] |
| Market → Portfolio | REST `GET /api/v1/market/quotes?symbols=AAPL,MSFT` | `symbol`, `currentPrice` | Respuesta `Quote[]` | [PROPUESTA] |
| Market → Alertas / Notification | Evento `PRICE_ALERT_TRIGGERED` | `symbol`, `currentPrice`, `targetPrice`, `userId` | `data` del evento | [IMPLEMENTADO] |

Todos los nombres de campo respetan los del PDF. Los campos adicionales (`previousPrice`, `changePercent`, `alertId`,
`condition`…) son opcionales para el consumidor.

## 2. Sobre común de los eventos [IMPLEMENTADO]

Cumple la regla del PDF: identificador único, tipo, fecha y hora, y datos de negocio.

```json
{
  "sequence": 42,
  "eventId": "5b3c3f5e-8a0e-4a51-9c6e-2f1d7c1b9a10",
  "eventType": "PRICE_ALERT_TRIGGERED",
  "occurredAt": "2026-12-10T22:41:05.123Z",
  "data": {
    "alertId": "c0a8012e-…",
    "userId": "11111111-1111-4111-8111-111111111111",
    "symbol": "AAPL",
    "currentPrice": 195.10,
    "targetPrice": 195.00,
    "condition": "ABOVE",
    "timestamp": "2026-12-10T22:41:05.123Z"
  }
}
```

`PRICE_UPDATED.data`: `{ "symbol", "currentPrice", "previousPrice", "timestamp" }`.

## 3. Cómo consumir el feed [IMPLEMENTADO]

```
GET /internal/v1/market/events?after=<último sequence procesado>&limit=100[&type=PRICE_UPDATED]
Authorization: Bearer <token de servicio con scope market:events:read>
→ 200 { "events": [ … ], "nextAfter": <sequence del último evento devuelto> }
```

1. El consumidor guarda `nextAfter` (empieza en 0) y lo envía como `after` en la siguiente lectura (por ejemplo, cada 1–2 s).
2. **Idempotencia del consumidor (obligatoria, PDF §4):** guardar los `eventId` procesados y **ignorar** uno repetido.
   Puede repetirse si el consumidor falla después de procesar y antes de guardar `nextAfter`.
3. El orden de `sequence` es el orden de confirmación: el Market Service serializa las escrituras de eventos con un
   bloqueo consultivo de transacción, así que leer "después de N" no se salta eventos.
4. Solo se registra un evento si su operación se confirmó (patrón *outbox*: mismo `COMMIT` que el cambio de precio
   o de alerta).

**Uso sugerido por módulo**

| Módulo | Qué leer | Para qué |
|---|---|---|
| Order (órdenes limitadas) | `type=PRICE_UPDATED` | Evaluar órdenes PENDING del `symbol` con `currentPrice` |
| Notification | `type=PRICE_ALERT_TRIGGERED` | Notificar a `userId` |
| Analytics | Ambos | Contar alertas disparadas y actividad de precios |

## 4. Seguridad y roles

| Ruta | Quién | Estado |
|---|---|---|
| `GET /api/v1/market/stocks`, `/quotes`, `/quotes/{symbol}` | Cualquier JWT válido (usuario o servicio) | [IMPLEMENTADO] |
| `/api/v1/market/alerts/**` | JWT con `user_id` (o `sub` UUID). Cada usuario solo ve y cancela sus alertas | [IMPLEMENTADO] |
| `/api/v1/market/admin/**` | Rol `ADMIN` (claim `roles`) **o** scope `market:admin` | [IMPLEMENTADO]. Nombre del claim de roles **[PENDIENTE]** con el estudiante 1 (configurable con `ROLES_CLAIM`) |
| `GET /internal/v1/market/events` | Scope `market:events:read` (o rol `ADMIN`) | [IMPLEMENTADO]. Emisión del token de servicio **[PENDIENTE]** |
| `/internal/**` en el gateway | No exponer | [PENDIENTE] |

Validación del JWT idéntica al User Service: firma (JWKS RS256 en integración, HS256 solo en `local`), `exp`, `iss`
exacto, `aud` y `user_id` con formato UUID.

## 5. Errores [IMPLEMENTADO]

RFC 9457 (`application/problem+json`) con `code`, igual que el User Service.

| `code` | HTTP | Cuándo |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Sin token o token inválido |
| `FORBIDDEN` | 403 | Falta el rol o scope |
| `USER_ID_REQUIRED` | 403 | Token sin `user_id` (p. ej. de servicio) en rutas de alertas |
| `STOCK_NOT_FOUND` | 404 | Símbolo fuera del catálogo |
| `ALERT_NOT_FOUND` | 404 | Alerta inexistente o de otro usuario |
| `ALERT_NOT_ACTIVE` | 409 | Cancelar una alerta ya disparada o cancelada |
| `CONCURRENT_MODIFICATION` | 409 | Conflicto de concurrencia (reintentar) |
| `VALIDATION_ERROR`, `BAD_REQUEST` | 400 | Cuerpo o parámetros inválidos |
| `SERVICE_UNAVAILABLE` | 503 | Base de datos no disponible (no se confirma nada) |
| `INTERNAL_ERROR` | 500 | Error inesperado (la transacción se revierte completa) |
