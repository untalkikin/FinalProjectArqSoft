# Contratos del Portfolio Service (v0.1.0)

Documento para los responsables de **Order** (estudiante 3), **Market** (estudiante 2), **User/Auth** (estudiante 1) y
**Analytics/Notification** (estudiante 6). Marcas:

- **[IMPLEMENTADO]**: así funciona hoy y está cubierto por pruebas.
- **[PROPUESTA]**: el Portfolio Service ya lo soporta, pero el equipo no lo ha confirmado.
- **[PENDIENTE]**: lo debe acordar el equipo.

## 1. Matriz de contratos

| Interacción | Mecanismo | Datos mínimos acordados (PDF §4) | Dónde | Estado |
|---|---|---|---|---|
| Order → Portfolio | REST `POST /internal/v1/portfolio/executions` | `orderId`, `userId`, `side`, `symbol`, `quantity`, `executionPrice` | Cuerpo de la petición | [IMPLEMENTADO] en Portfolio. Llamada desde Order **[PENDIENTE]** |
| Market → Portfolio | REST `GET /api/v1/market/quotes?symbols=AAPL,MSFT` (Portfolio llama) | `symbol`, `currentPrice`, `timestamp` | Respuesta `Quote[]` del Market Service | [IMPLEMENTADO] (`HttpMarketPriceClientTest`; de punta a punta con `scripts/demo.sh`) |
| User → Portfolio | Claim `user_id` (UUID) del JWT | `userId` | Token | [IMPLEMENTADO] (mismas reglas que User y Market) |
| Mock acordado | `MARKET_CLIENT_MODE=mock` | Precios fijos: AAPL 190.00, MSFT 410.00, GOOGL 165.00, AMZN 180.00, TSLA 220.00 | `MockMarketPriceClient` | [IMPLEMENTADO] (son los precios iniciales de la migración V2 del Market Service) |

Los nombres de campo respetan los del PDF. Portfolio ignora cualquier campo adicional que envíe Order (por ejemplo
`status`).

## 2. Order → Portfolio: registrar una ejecución

```
POST /internal/v1/portfolio/executions
Authorization: Bearer <token de servicio de Order con scope portfolio:write>
Content-Type: application/json

{ "orderId": "ord-2026-0001", "userId": "11111111-1111-4111-8111-111111111111",
  "side": "BUY", "symbol": "AAPL", "quantity": 10, "executionPrice": 191.35 }
```

| Respuesta | Significado | Qué debe hacer Order |
|---|---|---|
| `201` + `applied: true` | Posición actualizada | Nada más |
| `200` + `applied: false` | Ese `orderId` ya se había aplicado con los mismos datos. **No se aplica dos veces** | Tratarlo como éxito (era un reintento) |
| `409 INSUFFICIENT_POSITION` | Venta mayor que la tenencia. No se modificó nada ni se registró el `orderId` | No reintentar igual. Es un error de datos |
| `409 EXECUTION_CONFLICT` | El `orderId` ya existe con otros datos | Revisar: dos ejecuciones distintas con el mismo id |
| `400 VALIDATION_ERROR` | Campo faltante o inválido (`errors[]` indica cuál) | Corregir el mensaje |
| `401` / `403` | Token inválido o sin el scope `portfolio:write` | Revisar el token de servicio |
| `5xx` o sin respuesta | No se confirmó nada (todo o nada) | **Reintentar con el mismo `orderId`**: es seguro |

**Reglas de negocio [IMPLEMENTADO]**

- `BUY`: `averagePrice = (q₁·p₁ + q₂·p₂) / (q₁ + q₂)`, guardado con 4 decimales.
- `SELL`: solo reduce la cantidad. El costo promedio de lo que queda no cambia. Si llega a 0, la posición deja de
  mostrarse.
- Idempotencia: `orderId` es la clave primaria de `processed_executions` y se inserta **en la misma transacción** que
  el cambio de la posición. Dos copias simultáneas del mismo `orderId` resultan en un 201 y un 200, y la posición cambia
  una sola vez (probado con 16 peticiones concurrentes).
- Dos ejecuciones distintas del mismo usuario y símbolo se aplican en serie (bloqueo de fila `SELECT … FOR UPDATE`).

**Si el equipo usa el Bus de eventos en lugar de REST [PROPUESTA]:** el consumidor de Portfolio para el evento
`ORDER_EXECUTED` llamaría al mismo `ExecutionService` con el `data` del evento. La deduplicación por `orderId` ya cumple
la regla del PDF de ignorar eventos repetidos (cada orden se ejecuta una sola vez). Si Order llegara a tener ejecuciones
parciales, el id de idempotencia debería ser el de la ejecución (`executionId`) **[PENDIENTE]**.

## 3. Market → Portfolio: precios actuales

Portfolio pide **todos** los símbolos del usuario en una sola llamada y reenvía el JWT del usuario (los dos servicios
validan el mismo `iss` y `aud`):

```
GET {MARKET_BASE_URL}/api/v1/market/quotes?symbols=AAPL,MSFT,TSLA
Authorization: Bearer <JWT del usuario>
```

De la respuesta solo usa `symbol`, `currentPrice` y `timestamp`. Cualquier fallo (caída, tiempo agotado, 4xx/5xx o un
símbolo sin precio) produce `503 MARKET_UNAVAILABLE`. **Nunca** se devuelve un portafolio parcial ni con precios
inventados (escenario "Servicio externo no disponible"). El tiempo máximo se configura con `MARKET_TIMEOUT_MS`
(2000 ms por defecto).

## 4. Seguridad

| Ruta | Quién | Estado |
|---|---|---|
| `GET /api/v1/portfolio/me` | JWT con `user_id` (o `sub` UUID). Cada usuario ve **solo** su portafolio | [IMPLEMENTADO] |
| `GET /api/v1/portfolio/users/{userId}` | Rol `ADMIN` (claim `roles`). Un INVERSIONISTA recibe 403 | [IMPLEMENTADO]. Nombre del claim de roles **[PENDIENTE]** con el estudiante 1 (`ROLES_CLAIM`) |
| `POST /internal/v1/portfolio/executions` | Scope `portfolio:write` (token de servicio de Order) | [IMPLEMENTADO]. Emisión del token **[PENDIENTE]** |
| `/internal/**` en el gateway | No exponer | [PENDIENTE] |

## 5. Errores [IMPLEMENTADO]

RFC 9457 (`application/problem+json`) con `code`, igual que User y Market.

| `code` | HTTP | Cuándo |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Sin token o token inválido |
| `FORBIDDEN` | 403 | Falta el rol `ADMIN` o el scope `portfolio:write` |
| `USER_ID_REQUIRED` | 403 | Token sin `user_id` (por ejemplo, de servicio) en `/me` |
| `VALIDATION_ERROR`, `BAD_REQUEST` | 400 | Cuerpo o parámetros inválidos |
| `INSUFFICIENT_POSITION` | 409 | Venta mayor que la tenencia |
| `EXECUTION_CONFLICT` | 409 | `orderId` repetido con otros datos |
| `CONCURRENT_MODIFICATION` | 409 | Conflicto de concurrencia (reintentar) |
| `MARKET_UNAVAILABLE` | 503 | Market Service caído o sin todos los precios |
| `SERVICE_UNAVAILABLE` | 503 | Base de datos no disponible (no se confirma nada) |
| `INTERNAL_ERROR` | 500 | Error inesperado (la transacción se revierte completa) |
