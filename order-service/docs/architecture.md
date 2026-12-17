# Decisión: saga orquestada por Order, con outbox y consumo por consulta

## Contexto

Order coordina tres servicios con bases de datos propias: Wallet (dinero), Portfolio (títulos) y Market (precios). No
hay transacción distribuida: **un rollback SQL de Order no deshace una petición HTTP a Wallet**. La versión anterior
simulaba Wallet/Portfolio dentro de la base de Order; se sustituyó por la integración real.

## Decisión

1. **Saga orquestada por Order.** Cada operación es una secuencia de pasos locales (transacción corta en la base de
   Order) y pasos remotos (HTTP, siempre fuera de cualquier transacción):

   | Operación | Local | Remoto | Local |
   |---|---|---|---|
   | Crear | `RESERVING` | reservar dinero (Wallet) o títulos (Portfolio) | `PENDING` o `REJECTED` |
   | Ejecutar | `PENDING → EXECUTING` (precio fijado) | liquidar en Wallet y Portfolio | `EXECUTED` |
   | Cancelar | `PENDING → CANCELLING` | liberar la reserva | `CANCELLED` |
   | Anular | `RESERVING → ABORTING` (sin respuesta 30 s) | liberar por si se apartó | `REJECTED` |

2. **Idempotencia por `orderId`** en todos los comandos remotos: reintentar un paso es seguro. Wallet deduplica por
   `orderId` + `status`; Portfolio por `orderId` en reservas y ejecuciones.
3. **Compensación solo antes de ejecutar.** Una reserva no confirmada se libera. Una orden `EXECUTING` ya tiene precio
   y se completa hacia adelante (forward recovery), nunca se revierte.
4. **Una sola transición por orden.** Cada cambio de estado es un `UPDATE … WHERE status = <esperado>` bajo el lock
   `engine_lock`; si dos actores compiten (dos peticiones, el poller de Market, `RecoveryJob`), solo uno avanza y solo
   él emite el evento.
5. **Recuperación (`RecoveryJob`, cada 10 s).** Reintenta `EXECUTING`, `CANCELLING` y `ABORTING`, y anula `RESERVING`
   abandonados. Guarda `attempts` y `last_error`; después de 20 intentos deja la orden visible para revisión manual.
6. **Outbox.** `OrderPending/Executed/Cancelled/Rejected` se escriben en la misma transacción que el estado. Los
   consumidores (Analytics) los leen por `GET /internal/v1/events` con su propio cursor.
7. **Market por consulta.** Order lee el feed `PRICE_UPDATED` de Market con cursor persistente en
   `consumer_cursors`, en lugar de esperar un push: si Order está caído, al volver procesa lo pendiente.
8. **Tokens de servicio.** Order se autentica con client credentials contra User Service (scopes
   `wallet:write portfolio:write market:events:read`).

## Consecuencias

- Hay estados intermedios visibles (`RESERVING`, `EXECUTING`…): son honestos, una operación con un paso remoto
  pendiente no se presenta como terminada.
- Si Wallet no responde al crear, el cliente recibe 503 y puede reintentar con la misma `Idempotency-Key`.
- El lock global (`engine_lock`) sacrifica throughput a cambio de un razonamiento simple; suficiente para el alcance
  académico. Una evolución podría bloquear por orden.
- Entrega "al menos una vez" en ambos feeds, con deduplicación por `eventId` en el consumidor.
- No se implementan libro de órdenes, comisiones, divisas ni acciones fraccionarias.
