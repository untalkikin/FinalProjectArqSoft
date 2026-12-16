# Contratos de integración propuestos — Order Service

Son una propuesta basada en el PDF del proyecto y el contrato de identidad existente, **no acuerdos ya aceptados por el equipo**. No se cambia User Service. Todas las pruebas y demos usan datos sintéticos.

## Identidad y propiedad

El `userId` interno se lee del claim configurable `user_id` de un JWT válido. No lo envía el usuario en JSON y no se infiere de `sub`. Firma RS256/JWKS fuera de local; `iss`, audiencia y expiración obligatorios. El emisor y la configuración reales dependen del responsable de Auth. Los scopes de servicio siguientes deben acordarse con él.

## Cliente → Order

### Crear `POST /api/v1/orders`

Cabeceras: `Authorization: Bearer …`, `Content-Type: application/json`, `Idempotency-Key: compra-001`.

```json
{"type":"LIMIT","side":"BUY","symbol":"AAPL","quantity":2,"limitPrice":90}
```

Para MARKET, `type: "MARKET"` y omitir `limitPrice`. Si hay una cotización reciente, ejecuta al precio actual simulado, sin slippage ni comisiones en este alcance.

Respuesta 201 (o 200 si es replay), `Location: /api/v1/orders/{id}`:

```json
{
  "id":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  "userId":"11111111-1111-4111-8111-111111111111",
  "side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":2,
  "limitPrice":90,"reservedAmount":180,
  "status":"PENDING","executionPrice":null,
  "createdAt":"2026-12-14T15:00:00Z","updatedAt":"2026-12-14T15:00:00Z"
}
```

`reservedAmount` es la reserva monetaria inicial: para SELL es cero (se reservan títulos, no dinero). No significa saldo actualmente bloqueado si la orden ya es terminal.

Consultar: `GET /api/v1/orders/{id}` o `GET /api/v1/orders?limit=50&offset=0`. Solo datos propios, lista máxima de 100 por página; lista vacía si no hay órdenes. `404` para una orden ajena o inexistente.

Cancelar: `POST /api/v1/orders/{id}/cancel`, sin cuerpo. Devuelve la orden `CANCELLED`. Repetir es idempotente; cancelar una `EXECUTED` responde 409 y no altera nada.

## Market → Order

Entrada REST de cotizaciones: `POST /internal/v1/quotes`, scope propuesto `market:publish`. Es un comando HTTP deduplicado; no requiere broker.

```json
{
  "eventId":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
  "symbol":"AAPL",
  "currentPrice":85,
  "timestamp":"2026-12-14T15:00:01.123456Z"
}
```

Market asigna un ID estable al reintentar. El precio debe ser positivo y el reloj UTC razonablemente sincronizado. Respuestas:

```json
{"duplicate":false,"ignoredOlderQuote":false,"executed":1}
```

- Mismo `eventId` y datos equivalentes: `duplicate: true`, cero ejecuciones.
- Mismo `eventId` con datos diferentes: 409 `EVENT_ID_CONFLICT`.
- Tiempo igual/anterior a la última cotización del símbolo: se registra como recibido y se ignora; no revierte el precio más nuevo.
- Precio caducado (>300 s) o demasiado adelantado (>30 s): 400, no ejecuta órdenes. Precisión temporal persistida: microsegundos.
- Si falla la liquidación simulada, se revierte la transacción completa, incluida la marca de evento procesado; puede reintentarse con el mismo `eventId`.

## Order → Wallet / Portfolio / Analytics / Notification

Salida durable por polling: `GET /internal/v1/events?after=0&limit=50`, scope propuesto `orders:events:read`. Cada elemento tiene:

```json
{
  "sequence":2,
  "eventId":"cccccccc-cccc-4ccc-8ccc-cccccccccccc",
  "type":"OrderExecuted",
  "timestamp":"2026-12-14T15:00:01.223456Z",
  "data":{
    "orderId":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
    "userId":"11111111-1111-4111-8111-111111111111",
    "orderType":"LIMIT","side":"BUY","symbol":"AAPL","quantity":2,
    "limitPrice":90,"estimatedAmount":170,"executionPrice":85,"status":"EXECUTED"
  }
}
```

| Tipo | Datos / significado |
|---|---|
| `OrderPending` | Orden LIMIT aceptada/reservada en la demo; `estimatedAmount = quantity × limitPrice`. No es una compraventa definitiva. |
| `OrderExecuted` | Incluye `executionPrice`; importe `quantity × executionPrice`. Portfolio, Analytics y Notification deben reaccionar a este tipo, no a Pending. |
| `OrderCancelled` | Estado CANCELLED; no hay `executionPrice`. La reserva de demo ya se liberó. |

Una LIMIT favorable desde su creación puede emitir Pending y Executed en la misma transacción. MARKET emite solo Executed, porque se resuelve de inmediato o falla sin persistir una orden incompleta.

`sequence` es un cursor opaco creciente, no tiene que ser consecutivo (rollback puede dejar huecos). Guardar el máximo procesado exitosamente y usarlo como `after` siguiente. Cada consumidor mantiene su propio cursor y un registro de `eventId` aplicados **en la misma transacción que su efecto**. Releer la misma página es seguro solo si el consumidor deduplica. La lectura no borra ni confirma eventos; no hay relay automático ni limpieza/retención de producción en este alcance.

### Atención: Wallet real no se integra solo consumiendo estos eventos

En la demo el puerto `TradingGateway` reserva/libera/liquida dentro de la transacción JDBC y proyecta posiciones. Esto permite probar el ciclo sin depender de los estudiantes 4 y 5.

En la integración real Wallet debe confirmar la reserva antes de aceptar la orden y el débito antes de EXECUTED. El equipo debe acordar comandos idempotentes con `orderId`, `userId`, `side`, `symbol`, `quantity`, `estimatedAmount` y claves de operación, además de fallos y respuestas. Los eventos de salida no sustituyen ese protocolo ni autorizan a aplicar el mismo débito por dos canales. Portfolio debe actualizarse de forma idempotente a partir de una ejecución confirmada.

No existe un contrato de Wallet real en este repositorio. Por ello no se inventa una URL ni se conecta HTTP dentro de una transacción SQL fingiendo atomicidad. Ver la [decisión arquitectónica](architecture.md).

## Seguridad del despliegue compartido

- No exponer `/internal/**` en el API Gateway público.
- Emitir tokens de servicio con scopes separados de los tokens de usuario.
- No activar perfiles `local`/`test` en un entorno accesible externamente.
- No compartir la base ni credenciales de User Service: Order Service tiene sus propias migraciones/base.
- JWT de demo es solo para pruebas; no se agregaron claves ni servicios personales.

## Coordinación requerida

| Responsable | Acuerdo pendiente |
|---|---|
| Auth / estudiante 1 | JWKS, issuer, audiencias, `user_id`, tokens de servicio y scopes |
| Market / estudiante 2 | Entrega de cotizaciones controladas, catálogo, IDs y reloj |
| Wallet / estudiante 4 | Reserva, liberación y débito idempotentes; protocolo distribuido y recuperación |
| Portfolio / estudiante 5 | Consumir ejecuciones confirmadas; deduplicar por evento/orden |
| Analytics/Notification / estudiante 6 | Consumir OrderExecuted para resumen/notificación; cursor propio |
| Equipo | Recuperar código intermedio, integrar servicios y ejecutar el flujo grupal con fallo controlado |
