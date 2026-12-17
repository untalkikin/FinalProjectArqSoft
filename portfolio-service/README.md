# Portfolio Service — StockMarket 2.0

**Estudiante 5 · Rendimiento del portafolio.** Microservicio que calcula el **valor actual** y el **rendimiento** de
las posiciones de cada usuario con el precio actual del Market Service (o con un mock acordado). Además registra las
órdenes ejecutadas que informa Order. Versión `0.1.0`.

Sigue las mismas convenciones que el User Service y el Market Service: Java 21, Spring Boot 3.5.6, PostgreSQL 16 en
Docker, migraciones Flyway, OAuth2 Resource Server con las mismas reglas de JWT y errores RFC 9457 con `code`.

## Qué cubre del enunciado

| Requisito (PDF, estudiante 5) | Cómo se cumple |
|---|---|
| Mostrar símbolo, cantidad y precio promedio de adquisición | `GET /api/v1/portfolio/me`: `symbol`, `quantity`, `averagePrice` de cada posición |
| Consultar el precio actual del Market Service o usar un mock acordado | `MARKET_CLIENT_MODE=http` llama a `GET /api/v1/market/quotes?symbols=…`. `MARKET_CLIENT_MODE=mock` usa precios fijos acordados |
| Calcular el valor actual de cada posición y del portafolio | `marketValue` por posición y `totals.marketValue` |
| Calcular la ganancia o pérdida no realizada y el porcentaje de rendimiento | `unrealizedPnL` y `returnPercent`, por posición y en `totals` |
| Mostrar un resumen ordenado por valor de posición | `positions` ordenadas por `marketValue` descendente (a igual valor, por símbolo), con `weightPercent` |
| Pruebas de los cálculos | `PortfolioCalculatorTest` (sin Docker) y `PortfolioApiTest` (de punta a punta con precios controlados) |

**Integración (contrato Order → Portfolio del PDF §4):** `POST /internal/v1/portfolio/executions` recibe
`orderId, userId, side, symbol, quantity, executionPrice` y actualiza la posición. Es idempotente por `orderId`.

**Mejora secundaria (una, según las reglas):** un `ADMIN` puede consultar el portafolio de cualquier usuario con
`GET /api/v1/portfolio/users/{userId}`. Un inversionista solo puede ver el suyo.

## Cómo se calcula

```
costBasis     = quantity × averagePrice            (lo que costó la posición)
marketValue   = quantity × currentPrice            (lo que vale hoy)
unrealizedPnL = marketValue − costBasis            (ganancia o pérdida no realizada)
returnPercent = unrealizedPnL / costBasis × 100
weightPercent = marketValue / Σ marketValue × 100  (peso dentro del portafolio)
Total:  returnPercent = Σ unrealizedPnL / Σ costBasis × 100
```

- Importes y porcentajes con 2 decimales (HALF_UP), igual que el Market Service. La ganancia y el porcentaje se
  calculan sobre los importes ya redondeados, así las cifras mostradas cuadran entre sí.
- El rendimiento total se pondera por el dinero invertido. **No** es el promedio de los porcentajes de cada posición.
- Precio promedio tras una compra: `(q₁·p₁ + q₂·p₂) / (q₁ + q₂)`. Se guarda con 4 decimales para no acumular error.
  Una venta solo reduce la cantidad y no cambia el promedio.

**Ejemplo (datos de prueba de Ana, precios AAPL 190, MSFT 410 y TSLA 220):**

| Símbolo | Cantidad | Promedio | Precio actual | Costo | Valor actual | P&L | Rendimiento | Peso |
|---|---|---|---|---|---|---|---|---|
| AAPL | 10 | 180.00 | 190.00 | 1800.00 | 1900.00 | +100.00 | 5.56 % | 49.74 % |
| TSLA | 5 | 250.00 | 220.00 | 1250.00 | 1100.00 | −150.00 | −12.00 % | 28.80 % |
| MSFT | 2 | 400.00 | 410.00 | 800.00 | 820.00 | +20.00 | 2.50 % | 21.47 % |
| **Total** | | | | **3850.00** | **3820.00** | **−30.00** | **−0.78 %** | 100 % |

El promedio simple de 5.56, −12.00 y 2.50 sería −1.31 %. El rendimiento real del dinero invertido es −30 / 3850 = −0.78 %.

## Decisión arquitectónica

**El cálculo es una función pura, el precio es una estrategia y el registro de ejecuciones es idempotente y
transaccional.**

- **`PortfolioCalculator` no depende de Spring ni de la base de datos.** Los cálculos se prueban de forma aislada con
  cuentas hechas a mano, y el controlador solo arma la respuesta.
- **Precio actual como estrategia (`MarketPriceClient`).** `HttpMarketPriceClient` consulta el Market Service y
  `MockMarketPriceClient` usa el mock acordado. Se elige con `MARKET_CLIENT_MODE` sin tocar el dominio, así el módulo
  se puede demostrar por separado, como pide el PDF.
- **Una sola llamada a Market por consulta**, con todos los símbolos, reenviando el JWT del usuario y con un tiempo
  máximo (`MARKET_TIMEOUT_MS`). Si falta un precio o Market no responde: `503 MARKET_UNAVAILABLE`. Nunca se devuelve un
  portafolio parcial ni con precios inventados. No se mantiene una transacción abierta mientras se espera a Market.
- **Idempotencia por `orderId` en la misma transacción.** `INSERT … ON CONFLICT (order_id) DO NOTHING` en
  `processed_executions`. Si no inserta, es un reintento y no se aplica de nuevo (escenario "Evento duplicado"). Si la
  operación falla (por ejemplo, una venta sin acciones suficientes), se revierte todo, incluido el registro del
  `orderId` (escenario "no se confirma una operación incompleta").
- **Bloqueo de fila por posición (`SELECT … FOR UPDATE`) y `@Version`.** Dos ejecuciones del mismo usuario y símbolo
  se aplican en serie, así el promedio nunca se calcula sobre un valor desactualizado.

```mermaid
sequenceDiagram
    autonumber
    actor U as Usuario
    participant O as Order Service
    participant P as Portfolio Service
    participant DB as PostgreSQL (portfolio)
    participant M as Market Service
    O->>P: POST /internal/v1/portfolio/executions (scope portfolio:write)
    P->>DB: BEGIN · INSERT processed_executions ON CONFLICT DO NOTHING
    alt orderId ya registrado
        P-->>O: 200 applied=false (no se aplica dos veces)
    else nuevo
        P->>DB: SELECT positions … FOR UPDATE · UPDATE (cantidad, promedio) · COMMIT
        P-->>O: 201 applied=true
    end
    U->>P: GET /api/v1/portfolio/me (JWT con user_id)
    P->>DB: SELECT posiciones abiertas del usuario
    P->>M: GET /api/v1/market/quotes?symbols=AAPL,MSFT,TSLA (mismo JWT)
    alt Market responde con todos los precios
        P->>P: PortfolioCalculator: costo, valor, P&L, %, peso, orden
        P-->>U: 200 portafolio enriquecido
    else caído, lento o sin algún precio
        P-->>U: 503 MARKET_UNAVAILABLE
    end
```

## Requisitos

- Java 21 (JDK).
- Docker con Docker Compose v2 (PostgreSQL local y pruebas con Testcontainers).
- No hace falta instalar Maven: se incluye el wrapper (`./mvnw` en bash, `.\mvnw.cmd` en Windows).
- Opcional: Market Service en `http://localhost:8082` (perfil `local`). Sin él, use `MARKET_CLIENT_MODE=mock`.

## Ejecución desde un checkout limpio

Todos los comandos se ejecutan dentro de `portfolio-service/`.

```bash
cd portfolio-service
docker compose up -d --wait                                   # 1. PostgreSQL en localhost:5435
./mvnw spring-boot:run -Dspring-boot.run.profiles=local      # 2. Servicio en http://localhost:8084 (precios del Market Service)
#   Windows:  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
curl http://localhost:8084/actuator/health                    # 3. {"status":"UP"}
./scripts/demo.sh                                             # 4. Demostración completa (ver abajo)
```

**Demostración aislada, sin Market Service (mock acordado):**

```bash
MARKET_CLIENT_MODE=mock ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
#   PowerShell:  $env:MARKET_CLIENT_MODE="mock"; .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
```

**Todo en contenedores (opcional):** `docker compose --profile app up -d --build`. El contenedor busca el Market
Service en el puerto 8082 del host. Con `MARKET_CLIENT_MODE=mock docker compose --profile app up -d --build` no lo necesita.

> Puertos del equipo: User 8081/5433, Market 8082/5434, **Portfolio 8084/5435** (Order usa 8083). Pueden correr a la vez. Con el perfil
> `local` los tres comparten `JWT_SECRET`, `iss` y `aud`, así que un token de `/dev/tokens` de cualquiera sirve en todos.

## Configuración

| Variable | Obligatoria fuera de `local` | Valor por defecto / `local` | Descripción |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | — | `local` | `local` activa valores ficticios, HS256, `/dev/tokens` y los datos de prueba |
| `SERVER_PORT` | No | `8084` | Puerto HTTP |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | **Sí** | `jdbc:postgresql://localhost:5435/portfolio_service` / `portfolio_service` / `local-dev-password` | PostgreSQL |
| `JWT_JWK_SET_URI` | **Sí** | — | JWKS del emisor (RS256) |
| `JWT_ISSUER` | **Sí** | `stockmarket-local` | `iss` exacto |
| `JWT_AUDIENCES` | **Sí** | `stockmarket` | Audiencias aceptadas (separadas por comas) |
| `JWT_SECRET` | No se acepta | `local-dev-secret-change-me-0123456789abcdef` | HS256, **solo `local`** |
| `IDENTITY_USER_ID_CLAIM` | No | `user_id` | Claim con el UUID interno del usuario |
| `ROLES_CLAIM` | No | `roles` | Claim de roles (`ADMIN`, `INVERSIONISTA`) |
| `PORTFOLIO_WRITE_SCOPE` | No | `portfolio:write` | Scope del token de servicio de Order |
| `MARKET_CLIENT_MODE` | No | `http` | `http` (Market Service) o `mock` (precios fijos acordados) |
| `MARKET_BASE_URL` | No | `http://localhost:8082` | URL base del Market Service |
| `MARKET_TIMEOUT_MS` | No | `2000` | Tiempo máximo de conexión y lectura (≥ 100). Al superarlo: 503 |

Ejemplo con valores ficticios en [`.env.example`](.env.example).

### Migraciones (Flyway) y datos de prueba

| Migración | Contenido |
|---|---|
| `V1__create_positions.sql` | Tabla `positions`: PK `(user_id, symbol)`, cantidad ≥ 0, precio promedio, `version` |
| `V2__create_processed_executions.sql` | Tabla `processed_executions`: PK `order_id` (idempotencia del contrato Order → Portfolio) |

Con el perfil `local`, `LocalSeedData` crea al arrancar (con `ON CONFLICT DO NOTHING`, no duplica ni sobrescribe)
posiciones para los usuarios de prueba del User Service:

| Usuario | userId | Posiciones |
|---|---|---|
| Ana | `11111111-1111-4111-8111-111111111111` | AAPL 10 @ 180.00 · MSFT 2 @ 400.00 · TSLA 5 @ 250.00 |
| Bruno | `22222222-2222-4222-8222-222222222222` | GOOGL 20 @ 150.00 · AMZN 8 @ 175.00 |

## Endpoints

| Método | Ruta | Quién | Respuestas |
|---|---|---|---|
| `GET` | `/api/v1/portfolio/me` | Usuario (`user_id` del JWT) | 200 · 401 · 403 · 503 |
| `GET` | `/api/v1/portfolio/users/{userId}` | Rol `ADMIN` | 200 · 400 · 401 · 403 · 503 |
| `POST` | `/internal/v1/portfolio/executions` | Scope `portfolio:write` (Order) | 201 · 200 · 400 · 401 · 403 · 409 |
| `GET` | `/actuator/health` | Pública | 200 |
| `POST` | `/dev/tokens` | **Solo perfil `local`** | 200 (404 en otros perfiles) |

Contrato completo: [`docs/openapi.yaml`](docs/openapi.yaml). Matriz de contratos y reglas para Order y Market:
[`docs/portfolio-contract.md`](docs/portfolio-contract.md).

**Portafolio** (`GET /api/v1/portfolio/me`):

```json
{ "userId": "11111111-1111-4111-8111-111111111111", "valuedAt": "2026-12-13T22:41:05.123Z", "priceSource": "MOCK",
  "positions": [
    { "symbol": "AAPL", "quantity": 10, "averagePrice": 180.00, "currentPrice": 190.00,
      "priceTimestamp": "2026-12-13T22:41:05.123Z", "costBasis": 1800.00, "marketValue": 1900.00,
      "unrealizedPnL": 100.00, "returnPercent": 5.56, "weightPercent": 49.74 } ],
  "totals": { "costBasis": 3850.00, "marketValue": 3820.00, "unrealizedPnL": -30.00, "returnPercent": -0.78 } }
```

**Ejecución** (`POST /internal/v1/portfolio/executions`):

```json
{ "orderId": "ord-2026-0001", "userId": "11111111-1111-4111-8111-111111111111",
  "side": "BUY", "symbol": "AAPL", "quantity": 10, "executionPrice": 191.35 }
```

Respuesta 201 (aplicada) o 200 (reintento, `applied: false`), con el estado de la posición:
`"position": { "symbol": "AAPL", "quantity": 10, "averagePrice": 191.3500 }`.

| `code` | HTTP | Cuándo |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Sin token o token inválido |
| `FORBIDDEN` | 403 | Falta el rol `ADMIN` o el scope `portfolio:write` |
| `USER_ID_REQUIRED` | 403 | Token sin `user_id` (de servicio) en `/me` |
| `VALIDATION_ERROR`, `BAD_REQUEST` | 400 | Cuerpo o parámetros inválidos |
| `INSUFFICIENT_POSITION` | 409 | Venta mayor que la tenencia (no cambia nada) |
| `EXECUTION_CONFLICT` | 409 | `orderId` repetido con datos distintos |
| `MARKET_UNAVAILABLE` | 503 | Market Service caído, lento o sin algún precio |
| `SERVICE_UNAVAILABLE` | 503 | Base de datos no disponible |

## Demostración

`./scripts/demo.sh` (bash o Git Bash) recorre la demostración del PDF con curl:

0. Si el Market Service está arrancado: pausa el simulador y fija precios controlados (AAPL 190, MSFT 410, TSLA 220…).
1. Portafolio de Ana: **valor de adquisición vs. valor actual**, ordenado por valor.
2. Explicación del cálculo con las cifras del ejemplo.
3. Cambia AAPL a 200 en el Market Service y el portafolio se recalcula (AAPL +11.11 %, total +1.82 %).
4. Contrato Order → Portfolio con un usuario nuevo: compra, segunda compra (promedio 190), **ejecución duplicada (200,
   sin cambios)**, venta parcial y venta imposible (409).
5. Casos negativos: sin token (401), Bruno pide el portafolio de Ana (403), Ana usa la ruta interna (403) y un ADMIN
   consulta el portafolio de Ana (200).
6. Restaura AAPL y reanuda el simulador.

**Fallo controlado:** detenga el Market Service y ejecute `./scripts/demo.sh caida`. El portafolio responde
`503 MARKET_UNAVAILABLE` y el registro de ejecuciones sigue funcionando.

PowerShell, pasos clave:

```powershell
$P = "http://localhost:8084"
$ANA   = (Invoke-RestMethod -Method Post "$P/dev/tokens").access_token
$ORDER = (Invoke-RestMethod -Method Post "$P/dev/tokens?sub=order-service&scope=portfolio:write").access_token
Invoke-RestMethod -Headers @{ Authorization = "Bearer $ANA" } "$P/api/v1/portfolio/me" | ConvertTo-Json -Depth 5

$body = '{"orderId":"ord-ps-1","userId":"11111111-1111-4111-8111-111111111111","side":"BUY","symbol":"AMZN","quantity":4,"executionPrice":175.50}'
Invoke-RestMethod -Method Post -Headers @{ Authorization = "Bearer $ORDER" } -ContentType 'application/json' -Body $body "$P/internal/v1/portfolio/executions"
```

`/dev/tokens` acepta `sub` (por defecto `local-ana`), `userId`, `roles` (por defecto `INVERSIONISTA`), `scope`, `aud`
y `ttlSeconds`. Token de ADMIN: `?sub=local-admin&userId=33333333-3333-4333-8333-333333333333&roles=ADMIN`.

## Pruebas

```bash
./mvnw test          # requiere Docker en ejecución (Testcontainers, PostgreSQL 16)
./mvnw test -Dtest='PortfolioCalculatorTest,MockMarketPriceClientTest,HttpMarketPriceClientTest,RolesClaimConverterTest,SecurityConfigTest'   # sin Docker
```

Las pruebas de integración usan el perfil `local` con el **mock acordado** (precios controlados) y parten de un
portafolio vacío en cada prueba.

| Clase | Qué cubre |
|---|---|
| `PortfolioCalculatorTest` (sin Docker) | Ganancia, pérdida, rendimiento 0, redondeo HALF_UP, totales, orden por valor, peso, rendimiento total ≠ promedio, portafolio vacío, precio faltante o negativo, promedio ponderado tras compras |
| `MockMarketPriceClientTest`, `HttpMarketPriceClientTest` (sin Docker) | Precios del mock; cliente HTTP: URL, reenvío del JWT, caída, tiempo agotado, error HTTP o precio faltante → 503 |
| `RolesClaimConverterTest`, `SecurityConfigTest` (sin Docker) | Roles y scopes a autoridades; HS256 solo en `local`; `iss`/`aud` obligatorios |
| `PortfolioApiTest` | Consulta enriquecida con las cuentas a mano, orden por valor, portafolio vacío, ejecuciones reflejadas en la valoración, posiciones cerradas ocultas, cada usuario ve solo lo suyo, ADMIN sí / inversionista no en `/users/{id}`, token de servicio en `/me` |
| `ExecutionApiTest` | Primera compra, promedio ponderado, venta parcial, venta mayor que la tenencia (409 sin cambios), **ejecución duplicada (no se aplica dos veces)**, mismo `orderId` con otros datos, **16 copias simultáneas → un solo cambio**, 16 compras distintas simultáneas, validaciones, solo el token de Order |
| `MarketUnavailableTest` | **Market Service caído → 503** sin datos parciales ni cambios; portafolio vacío no necesita Market; las ejecuciones se siguen registrando |
| `SecurityApiTest` | Arranque y migraciones, 401 sin token / `aud` incorrecta / token basura, 403 en rutas internas |
| `OpenApiContractTest` | `docs/openapi.yaml` es válido, sus `$ref` resuelven y documenta exactamente las rutas implementadas |

### Escenarios obligatorios del PDF (§5) que tocan este módulo

| Escenario | Prueba |
|---|---|
| Precio alcanza el límite: la orden se refleja una sola vez en Portfolio | `ExecutionApiTest.duplicateExecutionIsNotAppliedTwice`, `concurrentCopiesOfTheSameExecutionApplyOnce` |
| Evento duplicado | Las mismas dos pruebas: el `orderId` repetido responde 200 y no cambia la posición |
| Usuario sin permiso | `PortfolioApiTest.investorCannotQueryAnotherUsersPortfolio`, `ExecutionApiTest.onlyOrdersServiceTokenCanRegisterExecutions`, `SecurityApiTest` |
| Servicio externo no disponible | `MarketUnavailableTest.portfolioWithPositionsReports503AndChangesNothing`; `sellingMoreThanHeldIsRejectedWithoutChanges` (operación rechazada sin confirmar nada) |

## Estructura

```
portfolio-service/
├── docker-compose.yml, Dockerfile, .env.example
├── scripts/demo.sh                   Demostración con curl (y fallo controlado: demo.sh caida)
├── docs/openapi.yaml                 Contrato HTTP
├── docs/portfolio-contract.md        Matriz de contratos con Order, Market y User
└── src/main/java/com/stockmarket/portfolioservice/
    ├── portfolio/   PortfolioCalculator (cálculo puro), Position, PortfolioService, PortfolioController
    ├── execution/   Contrato Order → Portfolio: ExecutionService (idempotente), ExecutionController
    ├── market/      MarketPriceClient: HttpMarketPriceClient (Market Service) y MockMarketPriceClient
    ├── security/    Resource Server, roles, userId desde el JWT
    ├── error/       Problem Details con code
    └── dev/         /dev/tokens y datos de prueba (solo local)
```

## Pendientes de acordar con el equipo

- Que Order llame a `POST /internal/v1/portfolio/executions` al ejecutar una orden, con un token de servicio con el
  scope `portfolio:write`, o que el equipo elija el Bus de eventos (ver [contrato](docs/portfolio-contract.md#2-order--portfolio-registrar-una-ejecución)).
- Si Order tendrá ejecuciones parciales: en ese caso la clave de idempotencia debe ser un `executionId`.
- Nombre del claim de roles que emitirá el estudiante 1 (`ROLES_CLAIM`, por defecto `roles`).
- El gateway no debe exponer `/internal/**`.
