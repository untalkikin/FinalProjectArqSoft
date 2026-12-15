# Wallet Service — StockMarket 2.0

**Estudiante 4 · Reserva de fondos y movimientos.** Este microservicio administra el saldo virtual de cada usuario y
lo divide en dos partes: el **disponible**, que se puede usar para una orden nueva, y el **reservado**, que queda
apartado mientras una orden limitada de compra sigue pendiente. Versión `0.1.0`.

Parte del Wallet del proyecto intermedio (Python + FastAPI + SQLite) y lo adapta a las convenciones que fijaron el
User Service y el Market Service: rutas `/api/v1` e `/internal/v1`, el mismo JWT (`iss`, `aud`, claim `user_id`,
claim `roles`) y errores RFC 9457 con `code`. Para los demás módulos da igual que este servicio esté en Python: se
comunican por HTTP con los mismos contratos.

## Qué cubre del enunciado

| Requisito (PDF, estudiante 4) | Cómo se cumple |
|---|---|
| Consultar saldo disponible y saldo reservado | `GET /api/v1/wallet/me` → `available`, `reserved`, `total` |
| Reservar fondos al registrar una orden limitada de compra | `POST /internal/v1/wallet/order-updates` con `status: PENDING` (o `POST …/reservations`) |
| Liberar la reserva si la orden se cancela | `status: CANCELLED` o `REJECTED` (o `POST …/reservations/{orderId}/release`) |
| Descontar el importe y registrar el movimiento al ejecutarse | `status: EXECUTED` (o `…/settle`): cobra `cantidad × precio de ejecución` y devuelve el sobrante |
| Evitar saldo disponible negativo | Validación dentro de una transacción `BEGIN IMMEDIATE` y restricciones `CHECK (≥ 0)` en la tabla |
| Procesar una solicitud repetida sin duplicar el movimiento | Idempotencia por `orderId`: clave única `TIPO:orderId` en `movements` y una sola reserva por orden |
| Historial mínimo de movimientos | `GET /api/v1/wallet/me/movements` con `DEPOSIT`, `RESERVE`, `RELEASE`, `DEBIT` y `CREDIT` |

**Mejora secundaria (una, según las reglas):** feed interno de eventos `GET /internal/v1/wallet/events`, con el mismo
formato que el del Market Service, para que Analytics y Notification se enteren de los movimientos sin
infraestructura nueva.

## Decisión arquitectónica

**La reserva es una pequeña máquina de estados, y la idempotencia vive en la base de datos.**

Cada orden de compra tiene a lo más una reserva. Nace `ACTIVE` y termina de una sola forma: `RELEASED` si la orden se
cancela o `SETTLED` si se ejecuta. Esto hace imposible, por diseño, cobrar una orden cancelada o devolver el dinero de
una orden ya cobrada, aunque los avisos de Order lleguen repetidos o en desorden.

- **Disponible y reservado se mueven juntos.** Reservar pasa dinero de una bolsa a la otra; el total no cambia hasta
  que la orden se ejecuta. Leer el saldo, validarlo y moverlo ocurre dentro de una misma transacción con el bloqueo de
  escritura tomado desde el inicio, así que dos órdenes simultáneas nunca ven el mismo saldo "viejo".
- **Una orden limitada puede ejecutarse por debajo del límite.** Se reserva `cantidad × precio límite`, pero se cobra
  `cantidad × precio de ejecución`. El sobrante regresa al disponible en el mismo paso y queda como un movimiento
  `RELEASE` en el historial.
- **Idempotencia sin memoria en el proceso.** Cada movimiento lleva la clave `TIPO:orderId`, que es única en la tabla.
  Un reintento de Order por timeout o un evento duplicado encuentra la clave y recibe el resultado original con la
  cabecera `Idempotent-Replayed: true`.
- **Contrato independiente del transporte.** `POST /internal/v1/wallet/order-updates` recibe la orden con exactamente
  los campos del PDF (`orderId, userId, side, symbol, quantity, estimatedAmount, status`) y decide qué hacer según el
  estado. Hoy llega por REST. Si el equipo pasa a eventos, el mismo método atiende el evento sin cambiar las reglas.
- **Outbox.** Cada evento se escribe en `wallet_events` dentro de la misma transacción que el movimiento.

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: Order registra compra limitada (PENDING)\nreserva estimatedAmount
    ACTIVE --> RELEASED: orden CANCELLED / REJECTED\nreservado → disponible
    ACTIVE --> SETTLED: orden EXECUTED\ncobra cantidad × precio real\nsobrante → disponible
    RELEASED --> [*]
    SETTLED --> [*]
```

```mermaid
sequenceDiagram
    autonumber
    participant O as Order Service
    participant W as Wallet Service
    participant DB as SQLite (wallet.db)
    O->>W: POST /internal/v1/wallet/order-updates {status: PENDING, estimatedAmount: 1050}
    W->>DB: BEGIN IMMEDIATE · ¿existe reserva para orderId?
    alt ya existe con los mismos datos
        W-->>O: 200 (Idempotent-Replayed: true)
    else disponible < estimatedAmount
        W->>DB: ROLLBACK
        W-->>O: 409 INSUFFICIENT_FUNDS (Order rechaza la orden)
    else
        W->>DB: disponible −1050 · reservado +1050 · reserva ACTIVE · movimiento RESERVE · evento · COMMIT
        W-->>O: 201 {action: RESERVE}
    end
    Note over O,W: El precio alcanza el límite y Order ejecuta a $104
    O->>W: POST …/order-updates {status: EXECUTED, executionPrice: 104}
    W->>DB: BEGIN IMMEDIATE · reserva ACTIVE → SETTLED · reservado −1050 · disponible +10 · DEBIT 1040 + RELEASE 10 · COMMIT
    W-->>O: 200 {action: SETTLE}
```

## Requisitos

- Python 3.11 o superior (el proyecto intermedio usó 3.11).
- No necesita Docker ni otra base de datos: SQLite viene con Python.

## Ejecución desde un checkout limpio

Todos los comandos se ejecutan dentro de `wallet-service/`.

**Windows (PowerShell):**

```powershell
cd wallet-service
py -m venv .venv
.\.venv\Scripts\Activate.ps1          # si PowerShell lo bloquea: Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
pip install -r requirements.txt
$env:WALLET_PROFILE = "local"
python -m app.main                     # Servicio en http://localhost:8085  ·  documentación en /docs
```

**Linux / macOS:**

```bash
cd wallet-service
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
WALLET_PROFILE=local python -m app.main
```

Comprobar: `curl http://localhost:8085/actuator/health` → `{"status":"UP"}`.

> User Service usa 8081, Market Service 8082 y Wallet **8085** (el mismo número final que en el proyecto intermedio),
> así que pueden correr a la vez. En el perfil `local` los tres comparten `JWT_SECRET`, `iss` y `aud`: un token de
> `/dev/tokens` de cualquiera de ellos sirve en los otros.

Con el perfil `local`, Wallet crea las carteras de los usuarios de prueba con $100,000.00: Ana
`11111111-1111-4111-8111-111111111111` y Bruno `22222222-2222-4222-8222-222222222222`, los mismos de los otros
servicios. La base queda en `data/wallet.db`. Borrar esa carpeta reinicia los saldos.

## Configuración

| Variable | Obligatoria fuera de `local` | Valor en `local` | Descripción |
|---|---|---|---|
| `WALLET_PROFILE` | — | `local` | Activa los valores ficticios, HS256, `/dev/tokens` y los usuarios de prueba |
| `SERVER_PORT` | No | `8085` | Puerto HTTP |
| `WALLET_DB_PATH` | No | `data/wallet.db` | Archivo SQLite |
| `JWT_JWK_SET_URI` | **Sí** | — | JWKS del emisor (RS256) |
| `JWT_ISSUER` | **Sí** | `stockmarket-local` | `iss` exacto |
| `JWT_AUDIENCES` | **Sí** | `stockmarket` | Audiencias aceptadas, separadas por comas |
| `JWT_SECRET` | No se acepta | `local-dev-secret-change-me-0123456789abcdef` | HS256, **solo `local`** |
| `IDENTITY_USER_ID_CLAIM` | No | `user_id` | Claim con el UUID del usuario |
| `ROLES_CLAIM` / `ADMIN_ROLE` | No | `roles` / `ADMIN` | Claim y rol de administración |
| `WALLET_WRITE_SCOPE` | No | `wallet:write` | Scope que necesita Order |
| `WALLET_READ_SCOPE` | No | `wallet:read` | Scope de solo lectura de reservas |
| `WALLET_EVENTS_SCOPE` | No | `wallet:events:read` | Scope del feed de eventos |
| `WALLET_INITIAL_BALANCE` | No | `100000.00` | Saldo con el que se abre una cartera |

Igual que los servicios en Java, fuera de `local` el servicio **no arranca** sin `JWT_JWK_SET_URI`, `JWT_ISSUER` y
`JWT_AUDIENCES`, y rechaza `JWT_SECRET`. Ejemplo en [`.env.example`](.env.example).

## Endpoints

| Método | Ruta | Quién | Respuestas |
|---|---|---|---|
| `GET` | `/api/v1/wallet/me` | Usuario | 200 · 401 · 403 · 404 |
| `GET` | `/api/v1/wallet/me/movements?limit=` | Usuario | 200 · 401 · 403 · 404 |
| `GET` | `/api/v1/wallet/me/reservations?status=` | Usuario | 200 · 401 · 403 · 404 |
| `GET` | `/api/v1/wallet/accounts/{userId}` | El propio usuario o `ADMIN` | 200 · 401 · 403 · 404 |
| `GET` | `/api/v1/wallet/accounts/{userId}/movements` | El propio usuario o `ADMIN` | 200 · 401 · 403 · 404 |
| `POST` | `/internal/v1/wallet/order-updates` | Scope `wallet:write` | 200 · 201 · 400 · 401 · 403 · 404 · 409 |
| `POST` | `/internal/v1/wallet/reservations` | Scope `wallet:write` | 201 · 200 · 400 · 401 · 403 · 404 · 409 |
| `GET` | `/internal/v1/wallet/reservations/{orderId}` | Scope `wallet:read` o `wallet:write` | 200 · 401 · 403 · 404 |
| `POST` | `/internal/v1/wallet/reservations/{orderId}/release` | Scope `wallet:write` | 200 · 401 · 403 · 404 · 409 |
| `POST` | `/internal/v1/wallet/reservations/{orderId}/settle` | Scope `wallet:write` | 200 · 400 · 401 · 403 · 404 · 409 |
| `POST` | `/internal/v1/wallet/debits` | Scope `wallet:write` | 201 · 200 · 400 · 401 · 403 · 404 · 409 |
| `POST` | `/internal/v1/wallet/credits` | Scope `wallet:write` | 201 · 200 · 400 · 401 · 403 · 404 · 409 |
| `PUT` | `/internal/v1/wallet/accounts/{userId}` | Scope `wallet:write` | 201 · 200 · 400 · 401 · 403 |
| `GET` | `/internal/v1/wallet/events?after=&limit=&type=` | Scope `wallet:events:read` | 200 · 400 · 401 · 403 |
| `GET` | `/actuator/health` | Pública | 200 |
| `POST` | `/dev/tokens` | **Solo perfil `local`** | 200 (404 en otros perfiles) |

Contrato HTTP completo: [`docs/openapi.json`](docs/openapi.json) (también interactivo en `http://localhost:8085/docs`).
Acuerdos con Order, Portfolio y Analytics: [`docs/wallet-contract.md`](docs/wallet-contract.md).

**Cartera** (`GET /api/v1/wallet/me`):

```json
{ "userId": "11111111-…", "available": 98950.0, "reserved": 1050.0, "total": 100000.0,
  "currency": "USD", "updatedAt": "2026-12-14T02:05:17.685Z" }
```

**Movimiento** (`GET /api/v1/wallet/me/movements`):

```json
{ "movementId": "uuid", "orderId": "8f2c…", "type": "DEBIT", "amount": 1040.0,
  "availableAfter": 98950.0, "reservedAfter": 10.0, "correlationId": "2e04191e0145", "createdAt": "…" }
```

### Errores

RFC 9457 (`application/problem+json`) con `code`, igual que User y Market:

| `code` | HTTP | Cuándo |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Sin token o token inválido (firma, `exp`, `iss`, `aud`, `user_id` que no es UUID) |
| `FORBIDDEN` | 403 | Falta el scope, o un usuario consulta una cartera ajena sin ser `ADMIN` |
| `USER_ID_REQUIRED` | 403 | Token de servicio en una ruta de usuario |
| `WALLET_NOT_FOUND` | 404 | El usuario no tiene cartera |
| `RESERVATION_NOT_FOUND` | 404 | No hay reserva para ese `orderId` |
| `INSUFFICIENT_FUNDS` | 409 | El disponible no alcanza (incluye `available` y `required`) |
| `RESERVATION_NOT_ACTIVE` | 409 | Liberar una reserva ya cobrada o cobrar una ya liberada |
| `SETTLEMENT_EXCEEDS_RESERVATION` | 409 | El importe ejecutado supera lo reservado |
| `IDEMPOTENCY_CONFLICT` | 409 | Mismo `orderId` con otros datos |
| `RESERVATION_EXISTS` / `ORDER_ALREADY_EXECUTED` | 409 | Mezclar cargo directo y reserva para la misma orden |
| `QUANTITY_MISMATCH` | 400 | Liquidar con una cantidad distinta a la reservada |
| `VALIDATION_ERROR` | 400 | Cuerpo inválido (incluye `errors`) |
| `SERVICE_UNAVAILABLE` | 503 | La base de datos falló; **no se confirmó nada** |
| `INTERNAL_ERROR` | 500 | Error inesperado (la transacción se revierte) |

## Demostración

Con el servicio corriendo en `local`, en otra terminal:

```powershell
python scripts\demo.py | Tee-Object demo-evidencia.txt
```

Recorre la demostración que pide el PDF: reservar fondos, cancelar y comprobar que el disponible se restaura, ejecutar
otra orden a un precio menor y verificar los movimientos. Además muestra una solicitud repetida, saldo insuficiente,
los casos sin permiso y el feed de eventos. La salida de una ejecución real está en
[`demo-evidencia.txt`](demo-evidencia.txt).

Probar a mano en PowerShell:

```powershell
$B = "http://localhost:8085"
$ANA   = (Invoke-RestMethod -Method Post "$B/dev/tokens").access_token
$ORDER = (Invoke-RestMethod -Method Post "$B/dev/tokens?sub=order-service&scope=wallet:write").access_token
$h = @{ Authorization = "Bearer $ANA" }; $ho = @{ Authorization = "Bearer $ORDER" }

Invoke-RestMethod -Headers $h "$B/api/v1/wallet/me"
$orden = '{"orderId":"ord-1","userId":"11111111-1111-4111-8111-111111111111","side":"BUY","symbol":"AAPL","quantity":10,"estimatedAmount":1050.00,"status":"PENDING"}'
Invoke-RestMethod -Method Post -Headers $ho -ContentType 'application/json' -Body $orden "$B/internal/v1/wallet/order-updates"
Invoke-RestMethod -Headers $h "$B/api/v1/wallet/me"                    # available 98950, reserved 1050
Invoke-RestMethod -Method Post -Headers $ho "$B/internal/v1/wallet/reservations/ord-1/release"
Invoke-RestMethod -Headers $h "$B/api/v1/wallet/me"                    # available 100000, reserved 0
```

## Pruebas

```bash
python -m pytest -v
```

Son 52 pruebas y tardan unos 2 segundos. Cada una levanta su propio Wallet con una base temporal, así que no tocan
`data/wallet.db`.

| Archivo | Qué cubre |
|---|---|
| `test_reservas.py` (19) | Saldo inicial, reservar, cancelar, ejecutar al límite y por debajo, estados finales, cobro mayor a lo reservado, saldo insuficiente, reservar todo el disponible, repetidas y conflictos, cargos y abonos directos |
| `test_contrato_order.py` (9) | `order-updates`: compra PENDING → CANCELLED, PENDING → EXECUTED, eventos duplicados, orden de mercado, venta, campos obligatorios, feed de eventos |
| `test_seguridad.py` (17) | 401 sin token, token basura, `aud`/`iss` incorrectos, expirado, otra firma, `user_id` no UUID; 403 por scope, token de servicio en ruta de usuario, cartera ajena; `ADMIN`; configuración insegura; modo JWKS (RS256 sí, HS256 no) |
| `test_concurrencia_y_fallas.py` (7) | **20 reservas simultáneas** con saldo para 10, **16 reservas iguales a la vez** → un movimiento, cancelar y ejecutar a la vez, **fallo a mitad de la transacción** → sin cambios parciales, validaciones 400 |

### Escenarios obligatorios del PDF (§5) que tocan este módulo

| Escenario | Prueba |
|---|---|
| Orden limitada no ejecutada | `test_orden_limitada_no_ejecutada_no_registra_cobro` |
| Cancelación de orden con reserva | `test_cancelar_libera_la_reserva_y_restaura_el_disponible` |
| Precio alcanza el límite (se cobra una sola vez) | `test_ejecutar_cobra_el_precio_real_y_libera_el_sobrante`, `test_ejecucion_repetida_se_aplica_una_sola_vez` |
| Saldo insuficiente | `test_saldo_insuficiente_rechaza_sin_dejar_saldo_negativo`, `test_veinte_reservas_simultaneas_nunca_dejan_saldo_negativo` |
| Evento duplicado | `test_evento_duplicado_no_aplica_dos_veces`, `test_la_misma_reserva_enviada_dieciseis_veces_a_la_vez_se_registra_una` |
| Usuario sin permiso | `test_inversionista_no_puede_usar_las_rutas_internas`, `test_un_usuario_no_ve_la_cartera_de_otro` |
| Servicio no disponible | `test_fallo_a_mitad_de_la_reserva_no_deja_cambios_parciales` |

## Estructura

```
wallet-service/
├── requirements.txt, pytest.ini, Dockerfile, .env.example
├── app/
│   ├── main.py        Rutas FastAPI, /dev/tokens (solo local) y arranque
│   ├── service.py     Reglas: reservar, liberar, liquidar, cargos, abonos y el adaptador order-updates
│   ├── db.py          SQLite: esquema y transacciones BEGIN IMMEDIATE
│   ├── security.py    Validación del JWT, roles y scopes
│   ├── errors.py      Problem Details con code
│   └── config.py      Variables de entorno
├── tests/             52 pruebas
├── scripts/demo.py    Demostración del PDF
├── docs/openapi.json  Contrato HTTP
├── docs/wallet-contract.md   Acuerdos con Order, Portfolio y Analytics/Notification
└── demo-evidencia.txt Salida de una ejecución de la demostración
```

## Pendientes de acordar con el equipo

- **Order (estudiante 3):** confirmar si usará `order-updates` (recomendado) o las operaciones explícitas, y que ante un
  503 o un timeout de Wallet no confirme la orden.
- Emisión del token de servicio con `wallet:write` para Order y `wallet:events:read` para Analytics/Notification.
- Quién abre la cartera de un usuario nuevo con `PUT /internal/v1/wallet/accounts/{userId}` (propuesta: el componente de
  alta, después de llamar al User Service).
- El gateway no debe exponer `/internal/**`.
