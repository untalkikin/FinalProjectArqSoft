# Analytics & Notification Service — StockMarket 2.0

**Estudiante 6 · Panel de actividad y notificaciones.** Módulos base: Analytics Service y Notification Service.
Versión `0.1.0`.

Construye un resumen de actividad consumiendo los eventos de Order junto con el **CSV de transacciones del
proyecto intermedio**, procesados con **MapReduce**, y genera una notificación cuando se ejecuta una orden o se
alcanza una alerta de precio.

## Qué pide el enunciado y dónde está

| Requisito | Implementación |
|---|---|
| Total de compras y ventas del periodo | `GET /api/v1/analytics/summary` → `totals.buys` / `totals.sells` (operaciones, acciones, importe) |
| Top 3 acciones por volumen de operaciones | `topSymbols` (por defecto nº de operaciones; `rankBy=quantity\|amount` como alternativa) |
| Notificación al ejecutarse una orden o alcanzarse una alerta | Eventos `ORDER_EXECUTED` / `PRICE_ALERT_TRIGGERED` → `GET /api/v1/notifications` |
| Reutilizar el CSV y el MapReduce del proyecto intermedio | `TradeCsvReader` + `MapReduceEngine` + `ActivitySummaryCalculator` (2 jobs). Evidencia en `processing` de cada respuesta |
| Endpoints o panel sencillo | Los dos: API REST documentada y panel en `http://localhost:8086/` |
| Demo: ejecutar operaciones, consultar el resumen y ver una notificación | Panel o `scripts/demo.sh` |

Decisión arquitectónica: [`docs/decision-arquitectonica.md`](docs/decision-arquitectonica.md) ·
Contrato de eventos: [`docs/contrato-eventos.md`](docs/contrato-eventos.md) ·
Contrato HTTP: [`docs/openapi.yaml`](docs/openapi.yaml) ·
Postman: [`postman/analytics-notification.postman_collection.json`](postman/analytics-notification.postman_collection.json)

## Arquitectura

```mermaid
flowchart LR
    O[Order Service] -- "ORDER_EXECUTED<br/>(token events:publish)" --> E
    M[Market Service] -- "PRICE_ALERT_TRIGGERED" --> E
    subgraph S[Analytics & Notification Service]
      E[POST /internal/v1/events<br/>validación + deduplicación por eventId] --> T[(trade_events)]
      E --> N[(notifications)]
      CSV[[CSV del proyecto intermedio]] --> MR
      T --> MR[MapReduce<br/>map → shuffle → reduce]
      MR --> A[GET /api/v1/analytics/summary]
      N --> B[GET /api/v1/notifications]
    end
    A --> P[Panel web / Postman]
    B --> P
```

```mermaid
sequenceDiagram
    autonumber
    participant O as Order Service
    participant S as Analytics & Notification
    participant DB as PostgreSQL
    actor U as Usuario (panel)
    O->>S: POST /internal/v1/events {eventId, ORDER_EXECUTED, payload}
    S->>S: Valida JWT (scope events:publish) y contrato
    S->>DB: BEGIN · INSERT processed_events ON CONFLICT DO NOTHING
    alt eventId ya procesado
        S-->>O: 200 DUPLICATE_EVENT (sin efectos)
    else nuevo
        S->>DB: INSERT trade_events ON CONFLICT (order_id) DO NOTHING
        S->>DB: INSERT notifications · COMMIT
        S-->>O: 202 PROCESSED
    end
    U->>S: GET /api/v1/analytics/summary?from&to (JWT)
    S->>S: CSV (en memoria) + trade_events del periodo → 2 jobs MapReduce
    S-->>U: totales, top 3, evidencia de procesamiento
    U->>S: GET /api/v1/notifications (JWT, user_id)
    S-->>U: notificaciones propias
```

## Requisitos

- Java 21 y Docker (PostgreSQL local y pruebas con Testcontainers). Maven no hace falta: se incluye `./mvnw`.

## Ejecución

```bash
cd analytics-notification-service
docker compose up -d --wait                                   # PostgreSQL en localhost:5436
./mvnw spring-boot:run -Dspring-boot.run.profiles=local      # http://localhost:8086
#   Windows: .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
curl http://localhost:8086/actuator/health                    # {"status":"UP"}
```

Abra **http://localhost:8086/** → "Token Ana" → "Ejecutar orden" → "Consultar resumen". La notificación aparece
en el panel a los pocos segundos. O ejecute `./scripts/demo.sh` (necesita `curl`; `jq` es opcional).

### Variables de entorno

| Variable | Perfil `local` | Descripción |
|---|---|---|
| `SERVER_PORT` | `8086` | Puerto HTTP |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5436/analytics_service` / `analytics_service` / `local-dev-password` | PostgreSQL (obligatorias fuera de `local`) |
| `JWT_JWK_SET_URI` | — | JWKS del emisor (RS256). Obligatoria fuera de `local` |
| `JWT_ISSUER` / `JWT_AUDIENCES` | `stockmarket-local` / `stockmarket` | Iguales que en user-service |
| `JWT_SECRET` | igual que user-service | HS256, **solo** perfil `local` |
| `EVENTS_SCOPE` | `events:publish` | Scope del token de servicio de Order/Market |
| `IDENTITY_USER_ID_CLAIM` | `user_id` | Claim con el UUID del usuario |
| `USER_SERVICE_URL` | `http://localhost:8081` | Emisor del token de servicio |
| `ANALYTICS_SERVICE_CLIENT_ID` / `ANALYTICS_SERVICE_CLIENT_SECRET` | `analytics-service` / `local-analytics-service-secret` | Credenciales de cliente (client credentials) |
| `ORDER_URL` / `MARKET_URL` | `http://localhost:8083` / `http://localhost:8082` | Feeds que se consultan. Vacía = ese feed desactivado |
| `EVENT_POLL_INTERVAL_MS` | `3000` | Frecuencia de consulta de los feeds |
| `ANALYTICS_HISTORY_CSV` | `classpath:data/trades-history.csv` | CSV del proyecto intermedio (`file:/ruta/archivo.csv` para usar el original) |
| `ANALYTICS_CSV_ZONE` | `UTC` | Zona de las fechas del CSV sin zona |
| `ANALYTICS_DEFAULT_PERIOD_DAYS` / `ANALYTICS_MAX_PERIOD_DAYS` | `30` / `366` | Periodo por defecto y máximo del resumen |

Como el emisor, la audiencia y el secreto local son los de user-service, un token de `POST
http://localhost:8081/dev/tokens?userId=…` también sirve aquí.

### Usar el CSV original del proyecto intermedio

```bash
ANALYTICS_HISTORY_CSV=file:/ruta/al/proyecto-intermedio/transacciones.csv ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Columnas obligatorias (se buscan por nombre, en cualquier orden): `symbol`, `side`, `quantity`, `executionPrice`,
`timestamp`. Se aceptan alias: `ticker`/`simbolo`, `type`/`tipo`/`operacion`, `qty`/`cantidad`/`shares`,
`price`/`precio`, `date`/`fecha`/`executedAt`. Opcionales: `orderId`, `userId`, `status` (sin `status` se asume
`EXECUTED`). Separador `,` o `;`. `side` acepta `BUY/SELL` y `COMPRA/VENTA`. Las filas inválidas se descartan y se
listan en el log; el número aparece en `processing.csv.rejectedRows`.

## Endpoints

| Método | Ruta | Acceso | Respuestas |
|---|---|---|---|
| `GET` | `/api/v1/analytics/summary?from&to&rankBy&top` | JWT de usuario | 200 · 400 · 401 |
| `GET` | `/api/v1/notifications?unreadOnly&limit` | JWT de usuario (solo las suyas) | 200 · 400 · 401 |
| `PATCH` | `/api/v1/notifications/{id}/read` | JWT de usuario (solo las suyas) | 200 · 401 · 404 |
| `POST` | `/internal/v1/events` | Token de servicio con `events:publish` | 202 · 200 (duplicado) · 400 · 401 · 403 · 503 |
| `GET` | `/` | Público (el panel pide el token) | Panel web |
| `GET` | `/actuator/health` | Público | 200 |
| `POST` | `/dev/tokens?sub&userId&scope` | **Solo perfil `local`** | 200 |

`from` es inclusivo y `to` exclusivo (ISO-8601, p. ej. `2026-11-01T00:00:00Z`). Sin `from`, se usan los últimos 30
días.

Respuesta real con el CSV de ejemplo y sin eventos todavía
(`from=2026-11-01T00:00:00Z&to=2027-01-01T00:00:00Z`):

```json
{
  "period": { "from": "2026-11-01T00:00:00Z", "to": "2027-01-01T00:00:00Z" },
  "totals": {
    "buys":  { "operations": 33, "quantity": 290, "amount": 72742.12 },
    "sells": { "operations": 23, "quantity": 228, "amount": 54902.80 }
  },
  "rankedBy": "OPERATIONS",
  "topSymbols": [
    { "rank": 1, "symbol": "AAPL", "operations": 16, "quantity": 164, "amount": 37419.89 },
    { "rank": 2, "symbol": "TSLA", "operations": 15, "quantity": 115, "amount": 39340.07 },
    { "rank": 3, "symbol": "NVDA", "operations": 11, "quantity": 106, "amount": 14528.70 }
  ],
  "processing": {
    "mapReduce": { "engine": "MapReduce (map → shuffle → reduce, en memoria)",
                   "jobs": ["totales-por-lado", "volumen-por-simbolo"],
                   "inputRecords": 60, "csvRecords": 60, "eventRecords": 0,
                   "recordsInPeriod": 56, "mapOutputPairs": 112, "distinctSymbols": 6 },
    "csv": { "location": "classpath:data/trades-history.csv", "available": true,
             "validRows": 60, "rejectedRows": 0, "error": null }
  }
}
```

`inputRecords` 60 → `recordsInPeriod` 56: la fase map descartó las 4 órdenes `CANCELLED`/`PENDING` del CSV.

**Cómo se calcula** (para la defensa): la fase *map* recibe cada operación del CSV y de los eventos, descarta las
que no están `EXECUTED` o caen fuera de `[from, to)` y emite `(lado, stats)` en un job y `(símbolo, stats)` en el
otro, donde `stats = (1 operación, cantidad, cantidad × precio)`. El *shuffle* agrupa por clave y *reduce* suma.
Del job por símbolo se ordena por operaciones (desempate: acciones, importe y, por último, orden alfabético) y se
toman los 3 primeros.

Errores: RFC 9457 con `code` (`UNAUTHENTICATED`, `FORBIDDEN`, `USER_ID_MISSING`, `VALIDATION_ERROR` con `errors`,
`NOTIFICATION_NOT_FOUND`, `PROCESSING_FAILED`, `BAD_REQUEST`, `INTERNAL_ERROR`).

### curl (perfil `local`)

```bash
B=http://localhost:8086; ANA=11111111-1111-4111-8111-111111111111
tok() { curl -s -X POST "$B/dev/tokens$1" | sed -E 's/.*"access_token":"([^"]+)".*/\1/'; }
USER=$(tok "?sub=local-ana&userId=$ANA"); SVC=$(tok "?sub=order-service&scope=events:publish")

curl -s -X POST $B/internal/v1/events -H "Authorization: Bearer $SVC" -H 'Content-Type: application/json' -d '{
  "eventId":"evt-1","eventType":"ORDER_EXECUTED","occurredAt":"2026-12-12T16:30:00Z",
  "payload":{"orderId":"ord-1","userId":"'$ANA'","symbol":"AAPL","side":"BUY","quantity":10,
             "executionPrice":230.5,"status":"EXECUTED"}}'                       # 202 PROCESSED (repetido: 200 DUPLICATE_EVENT)
curl -s -H "Authorization: Bearer $USER" "$B/api/v1/analytics/summary?from=2026-11-01T00:00:00Z&to=2027-01-01T00:00:00Z"
curl -s -H "Authorization: Bearer $USER" $B/api/v1/notifications
```

PowerShell:

```powershell
$B = "http://localhost:8086"; $ANA = "11111111-1111-4111-8111-111111111111"
$USER = (Invoke-RestMethod -Method Post "$B/dev/tokens?sub=local-ana&userId=$ANA").access_token
Invoke-RestMethod -Headers @{ Authorization = "Bearer $USER" } "$B/api/v1/analytics/summary?from=2026-11-01T00:00:00Z&to=2027-01-01T00:00:00Z"
Invoke-RestMethod -Headers @{ Authorization = "Bearer $USER" } "$B/api/v1/notifications"
```

## Pruebas

```bash
./mvnw test                                   # todas (requiere Docker en ejecución)
./mvnw test -Dtest='*Calculator*,*Csv*,*MapReduce*,*Payloads*,*Factory*'   # solo unitarias, sin Docker
```

| Clase | Tipo | Qué cubre |
|---|---|---|
| `MapReduceEngineTest` (3) | Unitaria | map → shuffle → reduce (word count), contadores, orden determinista |
| `TradeCsvReaderTest` (7) | Unitaria | Columnas por nombre y alias, `;`, comillas, BOM, fechas, filas inválidas con línea y motivo, cabecera incompleta |
| `ActivitySummaryCalculatorTest` (8) | Unitaria | Totales de compras/ventas, top 3 y desempates, `rankBy`, filtros por estado y periodo (`from` incluido, `to` excluido), contadores |
| `EventPayloadsTest` (8) | Unitaria | Contratos Order y Market, todos los errores juntos, orden no ejecutada sin precio, sobre inválido |
| `NotificationFactoryTest` (4) | Unitaria | Texto, destinatario y redondeo de las notificaciones |
| `EventsApiTest` (11) | Integración | 401/403, 202 + notificación, **eventId duplicado**, orderId duplicado, 8 entregas simultáneas → 1 aplicada, PENDING/CANCELLED ignorados, 400 con errores, JSON mal formado |
| `DatabaseFailureTest` (1) | Integración | **Base caída a mitad**: 503, nada guardado, el reintento funciona |
| `AnalyticsApiTest` (7) | Integración | Resumen con CSV de prueba controlado, CSV + eventos, duplicado no altera totales, `rankBy`, periodo vacío, 400 |
| `NotificationsApiTest` (6) | Integración | Cada usuario solo ve las suyas, marcar leída (idempotente), 404 para ajenas, 401 sin usuario en el token |

Las integraciones usan PostgreSQL 16 real (Testcontainers) y un emisor RS256 con JWKS por HTTP, igual que user-service.

### Escenarios obligatorios del enunciado que cubre este módulo

| Escenario | Dónde se prueba |
|---|---|
| Precio alcanza el límite → se refleja una sola vez | `EventsApiTest.sameOrderWithAnotherEventIdIsCountedOnlyOnce`, `AnalyticsApiTest.duplicateEventDoesNotChangeTheSummary` |
| Evento duplicado | `EventsApiTest.duplicateEventIdIsIgnored`, `concurrentDeliveriesOfTheSameEventApplyItOnce` |
| Usuario sin permiso | `EventsApiTest.userTokenWithoutScopeIsForbidden`, `NotificationsApiTest.anotherUsersNotificationLooksNotFound` |
| Servicio externo no disponible | `DatabaseFailureTest` (y CSV ausente: el servicio arranca y lo informa en `processing.csv`) |
| Orden limitada no ejecutada | `EventsApiTest.pendingOrCancelledOrderIsIgnoredWithoutEffects` |

## Evidencia de ejecución (para el entregable)

1. Captura de `./mvnw test` con `BUILD SUCCESS`.
2. Panel antes y después de "Ejecutar orden": cambian los totales y el top, y aparece la notificación.
3. "Reenviar último evento": el panel muestra `HTTP 200 → DUPLICATE_EVENT` y los totales no cambian.
4. Bloque "Evidencia de MapReduce" del panel (o `processing` del JSON): registros del CSV, pares emitidos, claves.
5. Colección Postman ejecutada con el *Runner* (todas las pruebas en verde).

## Estructura

```
analytics-notification-service/
├── docker-compose.yml, .env.example, scripts/demo.sh
├── docs/  openapi.yaml · contrato-eventos.md · decision-arquitectonica.md
├── postman/analytics-notification.postman_collection.json
└── src/main/java/com/stockmarket/analyticsservice/
    ├── mapreduce/     Motor MapReduce genérico (Java puro)
    ├── trades/        TradeRecord y lector del CSV del proyecto intermedio (Java puro)
    ├── analytics/     Jobs MapReduce del resumen (puro) + endpoint, fuente CSV y repositorio
    ├── notification/  Reglas de notificación (puro) + endpoints y repositorio
    ├── events/        Contratos, validación (puro) y procesamiento idempotente
    ├── security/      JWT igual que user-service, userId desde el claim user_id
    ├── error/         Problem Details (RFC 9457)
    └── dev/           Solo perfil local: POST /dev/tokens
```

## Supuestos y pendientes con el equipo

- **Formato del CSV del proyecto intermedio**: el incluido en `src/main/resources/data` es de ejemplo con las
  columnas del contrato. Para la entrega, sustituirlo por el CSV real (o apuntar `ANALYTICS_HISTORY_CSV`) y
  comprobar que las columnas coinciden con los alias admitidos.
- **Nombres de los eventos**: se proponen `ORDER_EXECUTED`/`ORDER_STATUS_CHANGED` y `PRICE_ALERT_TRIGGERED`.
  Confirmar con los Estudiantes 2 y 3 en el día de contratos.
- **Transporte**: HTTP interno. Si el equipo usa el bus del proyecto intermedio, añadir un listener que llame a
  `EventProcessingService.process(...)`.
- **"Volumen de operaciones"** se interpreta como número de operaciones ejecutadas; `rankBy=quantity` da el ranking
  por acciones negociadas si el profesor lo entiende así.
- **Roles** (Estudiante 1): el resumen es agregado y no expone datos personales, así que basta con estar autenticado.
  Si se exige ADMIN, es una línea en `SecurityConfig`.
- El gateway no debe exponer `/internal/**`.
