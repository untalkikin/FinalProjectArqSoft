# Market Service — StockMarket 2.0

**Estudiante 2 · Simulador de cotizaciones y alertas.** Microservicio responsable del **catálogo de acciones**, de la
**cotización simulada** (precio actual y variación porcentual) y de las **alertas de precio objetivo**. Versión `0.1.0`.

Sigue las mismas convenciones que el User Service: Java 21, Spring Boot 3.5.6, PostgreSQL 16 en Docker, migraciones
Flyway, OAuth2 Resource Server con las mismas reglas de JWT y errores RFC 9457 con `code`.

## Qué cubre del enunciado

| Requisito (PDF, estudiante 2) | Cómo se cumple |
|---|---|
| Mantener el catálogo de acciones existente | Tabla `stocks` (migraciones V1 y V2), `GET /api/v1/market/stocks` |
| Actualizar periódicamente el precio simulado de al menos tres acciones | `SimulatorScheduler`: cada 5 s (configurable) mueve las **5** acciones con un paseo aleatorio de ±2 % |
| Consultar el precio actual y la variación porcentual | `GET /api/v1/market/quotes/{symbol}`: `currentPrice`, `change`, `changePercent` (contra el precio de apertura del día) |
| Definir un precio objetivo y generar un evento o registro al alcanzarlo | `POST /api/v1/market/alerts`. Al alcanzarse: alerta `TRIGGERED` **y** evento `PRICE_ALERT_TRIGGERED` en `market_events` |
| Pruebas con precios controlados | Precio controlado `PUT /api/v1/market/admin/stocks/{symbol}/price` y modelo de precios determinista en pruebas |

**Mejora secundaria (una, según las reglas):** feed interno de eventos `GET /internal/v1/market/events` para que Order,
Notification y Analytics consuman `PRICE_UPDATED` y `PRICE_ALERT_TRIGGERED` sin infraestructura nueva.

## Decisión arquitectónica

**Outbox transaccional + feed REST, en lugar de publicar directo al broker.**

- Cada cambio de precio y cada alerta disparada escribe su evento en `market_events` **dentro de la misma
  transacción**. Si algo falla, se revierte todo: no hay precio sin evento ni evento sin precio. Es el escenario "no se
  confirma una operación incompleta" (probado en `SimulatorTickTest.failedTickLeavesNoPartialChanges`).
- Los consumidores leen por `sequence` y se deduplican por `eventId`, como pide el PDF. No hace falta desplegar nada
  nuevo. Si el equipo conecta el Bus del proyecto intermedio, un *relay* puede leer esta tabla y publicar en él sin
  cambiar el dominio.
- **Disparo único de alertas:** todo cambio de precio y todo cambio de estado de una alerta bloquea antes la fila de su
  acción (`SELECT … FOR UPDATE`). Los cambios por símbolo quedan en serie, así una alerta no se dispara dos veces ni se
  dispara y cancela a la vez. Además, `@Version` evita que una actualización pise a otra.
- **Precio como estrategia (`PriceModel`):** el simulador usa `RandomWalkPriceModel`; las pruebas lo sustituyen por un
  modelo determinista. Con `MARKET_SIMULATOR_SEED` la secuencia es reproducible para la demo.

```mermaid
sequenceDiagram
    autonumber
    participant S as SimulatorScheduler / Admin
    participant P as PriceSimulator
    participant DB as PostgreSQL
    participant C as Order / Notification
    S->>P: tick() o setPrice(symbol, price)
    P->>DB: BEGIN · SELECT stocks … FOR UPDATE
    loop cada acción
        P->>DB: UPDATE stocks (precio, anterior, apertura)
        P->>DB: INSERT market_events PRICE_UPDATED
        P->>DB: SELECT alertas ACTIVE del símbolo
        alt objetivo alcanzado
            P->>DB: UPDATE price_alerts → TRIGGERED
            P->>DB: INSERT market_events PRICE_ALERT_TRIGGERED
        end
    end
    P->>DB: COMMIT (todo o nada)
    C->>DB: GET /internal/v1/market/events?after=N (scope market:events:read)
    Note over C: ignora eventId ya procesados
```

## Requisitos

- Java 21 (JDK).
- Docker con Docker Compose v2 (PostgreSQL local y pruebas con Testcontainers).
- Maven no hace falta: se incluye el wrapper (`./mvnw`, o `.\mvnw.cmd` en Windows).

## Ejecución desde un checkout limpio

Todos los comandos se ejecutan dentro de `market-service/`.

```bash
cd market-service
docker compose up -d --wait                                   # 1. PostgreSQL en localhost:5434
./mvnw spring-boot:run -Dspring-boot.run.profiles=local      # 2. Servicio en http://localhost:8082
#   Windows:  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
curl http://localhost:8082/actuator/health                    # 3. {"status":"UP"}
./scripts/demo.sh                                             # 4. Demostración completa (ver abajo)
```

En el log se ve cada tick: `AAPL 191.35 (+0.71%)`. Al dispararse una alerta aparece `ALERTA DISPARADA …`.

Si `./mvnw` da "Permission denied" tras descomprimir el ZIP: `chmod +x mvnw`.

**Todo en contenedores (opcional):** `docker compose --profile app up -d --build` construye la imagen con el
`Dockerfile` y levanta servicio y base de datos.

> El User Service usa el puerto 8081 y la base 5433; el Market Service usa **8082** y **5434**, así que pueden correr
> a la vez. Con el perfil `local` comparten `JWT_SECRET`, `iss` y `aud`, de modo que un token de `/dev/tokens` de
> cualquiera de los dos sirve en ambos.

## Configuración

| Variable | Obligatoria fuera de `local` | Valor por defecto / `local` | Descripción |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | — | `local` | `local` activa valores ficticios, HS256 y `/dev/tokens` |
| `SERVER_PORT` | No | `8082` | Puerto HTTP |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | **Sí** | `jdbc:postgresql://localhost:5434/market_service` / `market_service` / `local-dev-password` | PostgreSQL |
| `JWT_JWK_SET_URI` | **Sí** | — | JWKS del emisor (RS256) |
| `JWT_ISSUER` | **Sí** | `stockmarket-local` | `iss` exacto |
| `JWT_AUDIENCES` | **Sí** | `stockmarket` | Audiencias aceptadas (separadas por comas) |
| `JWT_SECRET` | No se acepta | `local-dev-secret-change-me-0123456789abcdef` | HS256, **solo `local`** |
| `IDENTITY_USER_ID_CLAIM` | No | `user_id` | Claim con el UUID interno del usuario |
| `ROLES_CLAIM` / `ADMIN_ROLE` | No | `roles` / `ADMIN` | Claim y rol de administración |
| `MARKET_ADMIN_SCOPE` | No | `market:admin` | Scope alternativo de administración (tokens de servicio) |
| `MARKET_EVENTS_SCOPE` | No | `market:events:read` | Scope para el feed interno |
| `MARKET_SIMULATOR_ENABLED` | No | `true` | Activa el tick periódico |
| `MARKET_SIMULATOR_INTERVAL_MS` | No | `5000` | Milisegundos entre ticks (≥ 100) |
| `MARKET_SIMULATOR_MAX_STEP_PERCENT` | No | `2.0` | Cambio máximo por tick (±%) |
| `MARKET_SIMULATOR_MIN_PRICE` | No | `1.00` | Precio mínimo del simulador |
| `MARKET_SIMULATOR_SEED` | No | (aleatoria) | Semilla para una secuencia reproducible |
| `MARKET_SESSION_ZONE` | No | `America/Mexico_City` | Zona del "día bursátil" para la variación diaria |

Ejemplo con valores ficticios en [`.env.example`](.env.example).

### Migraciones (Flyway)

| Migración | Contenido |
|---|---|
| `V1__create_stocks.sql` | Tabla `stocks`: precio actual, anterior, de apertura y fecha de sesión |
| `V2__seed_stock_catalog.sql` | Catálogo: AAPL, MSFT, GOOGL, AMZN, TSLA con precios iniciales **ficticios** |
| `V3__create_price_alerts_and_events.sql` | Tablas `price_alerts` (con `CHECK` de estados) y `market_events` (outbox) |

> **Catálogo:** si el proyecto intermedio usa otros símbolos, ajuste `V2` **antes del primer arranque**. Después,
> cualquier cambio va en una migración nueva (`V4__…`), nunca editando una ya aplicada.

## Endpoints

| Método | Ruta | Quién | Respuestas |
|---|---|---|---|
| `GET` | `/api/v1/market/stocks` | Cualquier JWT válido | 200 · 401 |
| `GET` | `/api/v1/market/quotes?symbols=AAPL,MSFT` | Cualquier JWT válido | 200 · 400 · 401 · 404 |
| `GET` | `/api/v1/market/quotes/{symbol}` | Cualquier JWT válido | 200 · 401 · 404 |
| `POST` | `/api/v1/market/alerts` | Usuario (`user_id`) | 201 · 400 · 401 · 403 · 404 |
| `GET` | `/api/v1/market/alerts[?status=ACTIVE]` | Usuario: solo las suyas | 200 · 400 · 401 · 403 |
| `GET` | `/api/v1/market/alerts/{alertId}` | Usuario: solo las suyas | 200 · 401 · 403 · 404 |
| `DELETE` | `/api/v1/market/alerts/{alertId}` | Usuario: solo las suyas y activas | 200 · 401 · 403 · 404 · 409 |
| `PUT` | `/api/v1/market/admin/stocks/{symbol}/price` | `ADMIN` o `market:admin` | 200 · 400 · 401 · 403 · 404 |
| `POST` | `/api/v1/market/admin/simulator/tick` | `ADMIN` o `market:admin` | 200 · 401 · 403 |
| `GET` / `PUT` | `/api/v1/market/admin/simulator` | `ADMIN` o `market:admin` | 200 · 400 · 401 · 403 |
| `GET` | `/internal/v1/market/events?after=&limit=&type=` | Scope `market:events:read` | 200 · 400 · 401 · 403 |
| `GET` | `/actuator/health` | Pública | 200 |
| `POST` | `/dev/tokens` | **Solo perfil `local`** | 200 (404 en otros perfiles) |

Contrato completo: [`docs/openapi.yaml`](docs/openapi.yaml). Eventos y acuerdos con otros módulos:
[`docs/market-contract.md`](docs/market-contract.md).

**Cotización** (`GET /api/v1/market/quotes/AAPL`):

```json
{ "symbol": "AAPL", "name": "Apple Inc.", "currentPrice": 191.35, "previousPrice": 190.80,
  "openPrice": 190.00, "change": 1.35, "changePercent": 0.71, "timestamp": "2026-12-10T22:41:05.123Z" }
```

`changePercent = (currentPrice − openPrice) / openPrice × 100`, con 2 decimales (HALF_UP). `openPrice` es el primer
precio del día en `MARKET_SESSION_ZONE` y se reinicia con el primer cambio de un día nuevo.

**Alerta** (`POST /api/v1/market/alerts`): `{ "symbol": "AAPL", "targetPrice": 195.00, "condition": "ABOVE" }`.
`condition` es opcional: si falta, es `ABOVE` cuando el objetivo es ≥ al precio actual y `BELOW` en otro caso. `ABOVE`
se dispara con precio ≥ objetivo; `BELOW` con precio ≤ objetivo. Si el objetivo ya se cumple al crearla, la respuesta
es 201 con `status: TRIGGERED`.

## Demostración

`./scripts/demo.sh` recorre la demostración del PDF con curl. PowerShell equivalente de los pasos clave:

```powershell
$B = "http://localhost:8082"
$ANA   = (Invoke-RestMethod -Method Post "$B/dev/tokens").access_token
$ADMIN = (Invoke-RestMethod -Method Post "$B/dev/tokens?sub=local-admin&userId=33333333-3333-4333-8333-333333333333&roles=ADMIN").access_token
$h = @{ Authorization = "Bearer $ANA" }; $ha = @{ Authorization = "Bearer $ADMIN" }

Invoke-RestMethod -Headers $h "$B/api/v1/market/quotes/AAPL"; Start-Sleep 6
Invoke-RestMethod -Headers $h "$B/api/v1/market/quotes/AAPL"                       # precio distinto

Invoke-RestMethod -Method Put -Headers $ha -ContentType 'application/json' -Body '{"running":false}' "$B/api/v1/market/admin/simulator"
Invoke-RestMethod -Method Put -Headers $ha -ContentType 'application/json' -Body '{"price":100.00}' "$B/api/v1/market/admin/stocks/AAPL/price"
$alert = Invoke-RestMethod -Method Post -Headers $h -ContentType 'application/json' -Body '{"symbol":"AAPL","targetPrice":105.00}' "$B/api/v1/market/alerts"
Invoke-RestMethod -Method Put -Headers $ha -ContentType 'application/json' -Body '{"price":105.40}' "$B/api/v1/market/admin/stocks/AAPL/price"   # alertsTriggered = 1
Invoke-RestMethod -Headers $h "$B/api/v1/market/alerts/$($alert.alertId)"         # status = TRIGGERED
```

`/dev/tokens` acepta `sub` (por defecto `local-ana`), `userId` (por defecto el de Ana o Bruno según `sub`), `roles`
(por defecto `INVERSIONISTA`), `scope`, `aud` y `ttlSeconds`. Usuarios de prueba, iguales al User Service: Ana
`11111111-1111-4111-8111-111111111111` y Bruno `22222222-2222-4222-8222-222222222222`.

## Pruebas

```bash
./mvnw test          # requiere Docker en ejecución (Testcontainers, PostgreSQL 16)
./mvnw test -Dtest='PriceMathTest,StockTest,PriceAlertTest,RandomWalkPriceModelTest,RolesClaimConverterTest,SecurityConfigTest'   # sin Docker
```

Las de integración usan el perfil `local` con el simulador periódico **desactivado** y dejan todas las acciones en
100.00 antes de cada prueba, para trabajar con precios controlados.

| Clase | Qué cubre |
|---|---|
| `PriceMathTest`, `StockTest` (sin Docker) | Variación absoluta y porcentual, redondeo, reinicio del precio de apertura al cambiar de día |
| `PriceAlertTest` (sin Docker) | Condición deducida, límites inclusivos, disparo único, alerta cancelada |
| `RandomWalkPriceModelTest` (sin Docker) | Paso máximo ±%, 2 decimales, semilla reproducible, precio mínimo |
| `RolesClaimConverterTest`, `SecurityConfigTest` (sin Docker) | Roles y scopes a autoridades; HS256 solo en `local`, `iss`/`aud` obligatorios |
| `QuoteApiTest` | Catálogo, cotización, variación con precios controlados, evento `PRICE_UPDATED`, 404, precios inválidos sin cambios |
| `PriceAlertApiTest` | Disparo único con 104.99 / 105.40 / 107 / 103 / 108, `BELOW`, condición explícita, disparo inmediato, propiedad (404 a otro usuario), cancelación y 409, **16 cambios de precio simultáneos → 1 solo evento**, validaciones, token de servicio → 403 |
| `SimulatorTickTest` | Tick con modelo controlado (+1.00) actualiza las 5 acciones, evalúa alertas, **fallo a mitad del tick → sin cambios parciales** |
| `SchedulerTest` | Tick periódico real (200 ms): ≥ 3 acciones cambian, pausa y reanudación |
| `SecurityApiTest` | 401 sin token, `aud` incorrecta o token basura; 403 inversionista en admin; rol `ADMIN` y scope `market:admin` |
| `EventFeedTest` | Scope requerido, `/internal/**` denegado, orden, `eventId` únicos, paginación con `after`, filtro por tipo, parámetros inválidos |

### Escenarios obligatorios del PDF (§5) que tocan este módulo

| Escenario | Prueba |
|---|---|
| Evento duplicado / actualización aplicada dos veces | `PriceAlertApiTest.concurrentPriceChangesTriggerTheAlertOnlyOnce`, `alertTriggersOnceWhenTargetIsReached` |
| Usuario sin permiso | `SecurityApiTest`, `PriceAlertApiTest.usersOnlySeeAndCancelTheirOwnAlerts` |
| Servicio no disponible: se informa el error y no se confirma una operación incompleta | `SimulatorTickTest.failedTickLeavesNoPartialChanges`; BD caída → 503 `SERVICE_UNAVAILABLE` |

## Estructura

```
market-service/
├── docker-compose.yml, Dockerfile, .env.example
├── scripts/demo.sh                 Demostración con curl
├── docs/openapi.yaml               Contrato HTTP
├── docs/market-contract.md         Eventos y matriz de contratos con Order, Portfolio y Notification
└── src/main/java/com/stockmarket/marketservice/
    ├── stock/       Catálogo y cotizaciones (Stock, PriceMath, QuoteService, MarketController)
    ├── simulator/   PriceModel, RandomWalkPriceModel, PriceSimulator, SimulatorScheduler, AdminController
    ├── alert/       PriceAlert, AlertService, AlertController
    ├── event/       MarketEventStore (outbox) y feed interno
    ├── security/    Resource Server, roles, userId desde el JWT
    ├── error/       Problem Details con code
    └── dev/         /dev/tokens (solo local)
```

## Pendientes de acordar con el equipo

- Símbolos exactos del catálogo del proyecto intermedio (ajustar `V2` antes del primer arranque).
- Nombre del claim de roles que emitirá el estudiante 1 (`ROLES_CLAIM`, por defecto `roles`).
- Emisión de los tokens de servicio con `market:events:read` para Order y Notification.
- Si se usa el Bus de eventos del proyecto intermedio: un *relay* que publique `market_events` en él.
