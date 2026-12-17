# Guía de ejecución, pruebas y presentación: Portfolio Service

**Estudiante 5 · Rendimiento del portafolio** · StockMarket 2.0 · versión `0.1.0`

Esta guía cubre **solo el Portfolio Service**. Los demás servicios (User, Market, Order…) solo se mencionan cuando
Portfolio se comunica con ellos.

Contenido:

1. [Pasos rápidos](#1-pasos-rápidos)
2. [Requisitos](#2-requisitos)
3. [Ejecución completa](#3-ejecución-completa)
4. [Pruebas automatizadas](#4-pruebas-automatizadas)
5. [Demostración manual](#5-demostración-manual)
6. [Qué se cumple del enunciado y cómo](#6-qué-se-cumple-del-enunciado-y-cómo)
7. [Cómo se calcula el rendimiento](#7-cómo-se-calcula-el-rendimiento)
8. [Decisiones de arquitectura](#8-decisiones-de-arquitectura)
9. [Solución de problemas](#9-solución-de-problemas)
10. [Guion de presentación](#10-guion-de-presentación)

---

## 1. Pasos rápidos

Todo se ejecuta dentro de `portfolio-service/`.

### Opción A: con Docker (la recomendada)

```powershell
cd portfolio-service
docker compose up -d --wait                       # PostgreSQL en localhost:5435
$env:MARKET_CLIENT_MODE="mock"                    # precios fijos acordados (no necesita el Market Service)
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
```

En otra terminal (Git Bash):

```bash
cd portfolio-service
curl http://localhost:8084/actuator/health        # {"status":"UP"}
./scripts/demo.sh                                 # demostración completa
```

### Opción B: sin Docker

1. Instale PostgreSQL 16 en Windows y cree la base y el usuario:

   ```sql
   CREATE USER portfolio_service WITH PASSWORD 'local-dev-password';
   CREATE DATABASE portfolio_service OWNER portfolio_service;
   ```

2. Arranque el servicio apuntando a ese PostgreSQL (puerto 5432 por defecto):

   ```powershell
   $env:DB_URL="jdbc:postgresql://localhost:5432/portfolio_service"
   $env:MARKET_CLIENT_MODE="mock"
   .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
   ```

3. Ejecute `./scripts/demo.sh` igual que en la opción A.

### Solo explicar los cálculos (sin Docker ni base de datos)

```powershell
.\mvnw.cmd test "-Dtest=PortfolioCalculatorTest,MockMarketPriceClientTest,HttpMarketPriceClientTest,RolesClaimConverterTest,SecurityConfigTest"
```

### Qué funciona con cada configuración

| Qué | Sin nada | PostgreSQL nativo | Docker |
|---|:-:|:-:|:-:|
| Pruebas unitarias (cálculos, cliente de Market, seguridad) | ✅ | ✅ | ✅ |
| Servicio en marcha + `demo.sh` con precios mock | ❌ | ✅ | ✅ |
| Pruebas de integración (`PortfolioApiTest`, `ExecutionApiTest`…) | ❌ | ❌ | ✅ |
| Recálculo al cambiar un precio (paso 3 de la demo) | ❌ | Requiere Market Service | Requiere Market Service |

---

## 2. Requisitos

| Herramienta | Para qué | Obligatoria |
|---|---|---|
| Java 21 (JDK) | Compilar y ejecutar | Sí |
| Maven | No hace falta: se incluye el wrapper `mvnw` / `mvnw.cmd` | No |
| Docker + Docker Compose v2 | PostgreSQL local y pruebas de integración (Testcontainers) | Recomendada |
| PostgreSQL 16 | Solo si no usa Docker | Alternativa a Docker |
| Git Bash + curl | Ejecutar `scripts/demo.sh` | Para la demo |
| `jq` | Que la demo muestre el JSON formateado | Opcional |
| Market Service en `:8082` | Precios reales en lugar del mock | Opcional |

Puertos del equipo: User 8081/5433, Market 8082/5434, **Portfolio 8084/5435** (Order usa 8083). No chocan entre sí.

---

## 3. Ejecución completa

### 3.1 Base de datos

```powershell
docker compose up -d --wait          # contenedor portfolio-service-db, PostgreSQL 16 en localhost:5435
docker compose ps                    # debe aparecer "healthy"
```

Al arrancar el servicio, **Flyway** crea las tablas:

| Migración | Contenido |
|---|---|
| `V1__create_positions.sql` | `positions`: PK `(user_id, symbol)`, cantidad ≥ 0, precio promedio, `version` |
| `V2__create_processed_executions.sql` | `processed_executions`: PK `order_id` (idempotencia) |

Con el perfil `local`, `LocalSeedData` carga posiciones de prueba (sin duplicar ni sobrescribir):

| Usuario | userId | Posiciones |
|---|---|---|
| Ana | `11111111-1111-4111-8111-111111111111` | AAPL 10 @ 180.00 · MSFT 2 @ 400.00 · TSLA 5 @ 250.00 |
| Bruno | `22222222-2222-4222-8222-222222222222` | GOOGL 20 @ 150.00 · AMZN 8 @ 175.00 |

### 3.2 Arrancar el servicio

Hay dos modos para obtener el precio actual. Se eligen con `MARKET_CLIENT_MODE`, sin cambiar código:

| Modo | Comando (PowerShell) | Precios |
|---|---|---|
| `mock` (demo aislada) | `$env:MARKET_CLIENT_MODE="mock"; .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"` | Fijos: AAPL 190, MSFT 410, GOOGL 165, AMZN 180, TSLA 220 |
| `http` (por defecto) | `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"` | Del Market Service en `http://localhost:8082` |

En bash: `MARKET_CLIENT_MODE=mock ./mvnw spring-boot:run -Dspring-boot.run.profiles=local`.

Comprobar que está arriba:

```bash
curl http://localhost:8084/actuator/health     # {"status":"UP"}
```

### 3.3 Todo en contenedores (opcional)

```powershell
$env:MARKET_CLIENT_MODE="mock"; docker compose --profile app up -d --build
```

### 3.4 Configuración

Con el perfil `local` todo tiene un valor por defecto ficticio. Las variables principales son:

| Variable | Valor en `local` | Descripción |
|---|---|---|
| `SERVER_PORT` | `8084` | Puerto HTTP |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5435/portfolio_service` / `portfolio_service` / `local-dev-password` | PostgreSQL |
| `JWT_SECRET` | `local-dev-secret-change-me-0123456789abcdef` | HS256, **solo en `local`** (igual en todos los servicios) |
| `JWT_ISSUER` / `JWT_AUDIENCES` | `stockmarket-local` / `stockmarket` | `iss` y `aud` exigidos |
| `JWT_JWK_SET_URI` | — | RS256, obligatoria fuera de `local` |
| `MARKET_CLIENT_MODE` | `http` | `http` o `mock` |
| `MARKET_BASE_URL` | `http://localhost:8082` | URL del Market Service |
| `MARKET_TIMEOUT_MS` | `2000` | Tiempo máximo; si se supera: 503 |
| `PORTFOLIO_WRITE_SCOPE` | `portfolio:write` | Scope del token de Order |

Ejemplo completo en [`.env.example`](.env.example).

### 3.5 Detener

```powershell
# Ctrl+C en la terminal del servicio
docker compose down          # detiene PostgreSQL (los datos se conservan en el volumen)
docker compose down -v       # además borra los datos
```

---

## 4. Pruebas automatizadas

### 4.1 Comandos

```powershell
.\mvnw.cmd test                                   # todas (requiere Docker en ejecución)
.\mvnw.cmd test "-Dtest=PortfolioCalculatorTest,MockMarketPriceClientTest,HttpMarketPriceClientTest,RolesClaimConverterTest,SecurityConfigTest"   # sin Docker
.\mvnw.cmd test "-Dtest=ExecutionApiTest"         # una sola clase
```

Las pruebas de integración levantan su propio PostgreSQL 16 con Testcontainers. No usan la base de `docker compose`
ni el Market Service. Usan el mock acordado y parten de un portafolio vacío en cada prueba.

### 4.2 Qué cubre cada clase

| Clase | Docker | Qué demuestra |
|---|:-:|---|
| `PortfolioCalculatorTest` | No | Ganancia, pérdida, rendimiento 0, redondeo HALF_UP, totales, orden por valor (y por símbolo si empatan), peso, **rendimiento total ≠ promedio de rendimientos**, portafolio vacío, precio faltante o negativo, promedio ponderado tras varias compras |
| `MockMarketPriceClientTest` | No | Precios fijos acordados; símbolo desconocido → 503 |
| `HttpMarketPriceClientTest` | No | URL correcta, reenvío del JWT, una sola llamada con todos los símbolos, caída, tiempo agotado, error HTTP o precio faltante → 503 |
| `RolesClaimConverterTest` | No | Roles y scopes del JWT a autoridades de Spring |
| `SecurityConfigTest` | No | HS256 solo en `local`; `iss`/`aud` obligatorios; secreto corto rechazado |
| `PortfolioApiTest` | Sí | Consulta enriquecida con cuentas hechas a mano, orden por valor, portafolio vacío, ejecuciones reflejadas, posiciones cerradas ocultas, cada usuario ve solo lo suyo, ADMIN sí / inversionista no en `/users/{id}` |
| `ExecutionApiTest` | Sí | Primera compra, promedio ponderado, venta parcial, venta mayor que la tenencia (409 sin cambios), **ejecución duplicada no se aplica dos veces**, mismo `orderId` con otros datos (409), **16 copias simultáneas → un solo cambio**, 16 compras distintas simultáneas, solo el token de Order |
| `MarketUnavailableTest` | Sí | **Market caído → 503** sin datos parciales; portafolio vacío no necesita Market; las ejecuciones se siguen registrando |
| `SecurityApiTest` | Sí | Arranque y migraciones; 401 sin token / `aud` incorrecta / token basura; 403 en rutas internas |
| `OpenApiContractTest` | Sí | `docs/openapi.yaml` es válido y documenta exactamente las rutas implementadas |

### 4.3 Escenarios obligatorios del PDF (§5) que tocan este módulo

| Escenario | Prueba que lo demuestra |
|---|---|
| Precio alcanza el límite: la orden se refleja **una sola vez** en Portfolio | `ExecutionApiTest.duplicateExecutionIsNotAppliedTwice`, `concurrentCopiesOfTheSameExecutionApplyOnce` |
| Evento duplicado | Las mismas dos pruebas: el `orderId` repetido responde 200 y no cambia la posición |
| Usuario sin permiso | `PortfolioApiTest.investorCannotQueryAnotherUsersPortfolio`, `ExecutionApiTest.onlyOrdersServiceTokenCanRegisterExecutions`, `SecurityApiTest` |
| Servicio externo no disponible | `MarketUnavailableTest.portfolioWithPositionsReports503AndChangesNothing` |
| Operación incompleta no se confirma | `ExecutionApiTest.sellingMoreThanHeldIsRejectedWithoutChanges` |

---

## 5. Demostración manual

### 5.1 Script automático

```bash
./scripts/demo.sh                   # demo completa
./scripts/demo.sh | tee demo-evidencia.txt    # y guarda la salida como evidencia
```

| Paso | Qué muestra | Resultado esperado |
|---|---|---|
| 0 | Si el Market Service está arriba, pausa su simulador y fija precios controlados | Precios AAPL 190, MSFT 410, TSLA 220… |
| 1 | Portafolio de Ana: costo vs. valor actual, ordenado por valor | AAPL, TSLA, MSFT; total −30.00 (−0.78 %) |
| 2 | Explicación del cálculo con las cifras de AAPL y los totales | Ver [§7](#7-cómo-se-calcula-el-rendimiento) |
| 3 | *(solo con Market Service)* AAPL pasa a 200 y el portafolio se recalcula | AAPL +11.11 %, total +70.00 (+1.82 %) |
| 4a | Usuario nuevo compra 10 AAPL @ 180 | 201, posición 10 @ 180.0000 |
| 4b | Compra 10 AAPL @ 200 | 201, promedio 190.0000 |
| 4c | **Order reenvía la misma ejecución** | **200, `applied: false`**, sigue en 20 |
| 4d | Vende 5 @ 210 | 201, quedan 15, promedio 190.0000 |
| 4e | Vende 100 (más de lo que tiene) | **409 `INSUFFICIENT_POSITION`**, sin cambios |
| 5 | Sin token / Bruno pide el de Ana / Ana usa la ruta interna / ADMIN pide el de Ana | 401 / 403 / 403 / 200 |
| 6 | *(solo con Market Service)* Restaura AAPL y reanuda el simulador | — |

**Fallo controlado** (Portfolio en modo `http`, Market Service detenido):

```bash
./scripts/demo.sh caida      # portafolio → 503 MARKET_UNAVAILABLE; la ejecución sigue registrándose (201)
```

### 5.2 Paso a paso en PowerShell

```powershell
$P = "http://localhost:8084"

# Tokens de desarrollo (solo perfil local)
$ANA   = (Invoke-RestMethod -Method Post "$P/dev/tokens").access_token
$BRUNO = (Invoke-RestMethod -Method Post "$P/dev/tokens?sub=local-bruno").access_token
$ADMIN = (Invoke-RestMethod -Method Post "$P/dev/tokens?sub=local-admin&userId=33333333-3333-4333-8333-333333333333&roles=ADMIN").access_token
$ORDER = (Invoke-RestMethod -Method Post "$P/dev/tokens?sub=order-service&scope=portfolio:write").access_token

# 1. Portafolio de Ana
Invoke-RestMethod -Headers @{ Authorization = "Bearer $ANA" } "$P/api/v1/portfolio/me" | ConvertTo-Json -Depth 5

# 2. Order registra una ejecución (repítalo: la segunda vez responde applied=false)
$body = '{"orderId":"ord-ps-1","userId":"11111111-1111-4111-8111-111111111111","side":"BUY","symbol":"AMZN","quantity":4,"executionPrice":175.50}'
Invoke-RestMethod -Method Post -Headers @{ Authorization = "Bearer $ORDER" } -ContentType 'application/json' -Body $body "$P/internal/v1/portfolio/executions"

# 3. ADMIN consulta el portafolio de Ana (mejora secundaria)
Invoke-RestMethod -Headers @{ Authorization = "Bearer $ADMIN" } "$P/api/v1/portfolio/users/11111111-1111-4111-8111-111111111111" | ConvertTo-Json -Depth 5

# 4. Bruno intenta lo mismo → 403
Invoke-WebRequest -SkipHttpErrorCheck -Headers @{ Authorization = "Bearer $BRUNO" } "$P/api/v1/portfolio/users/11111111-1111-4111-8111-111111111111" | Select-Object StatusCode, Content
```

`/dev/tokens` acepta `sub`, `userId`, `roles`, `scope`, `aud` y `ttlSeconds`. Con el perfil `local` los tokens de
User, Market y Portfolio son intercambiables (mismo secreto, `iss` y `aud`).

### 5.3 Endpoints

| Método | Ruta | Quién | Respuestas |
|---|---|---|---|
| `GET` | `/api/v1/portfolio/me` | Usuario (`user_id` del JWT) | 200 · 401 · 403 · 503 |
| `GET` | `/api/v1/portfolio/users/{userId}` | Rol `ADMIN` | 200 · 400 · 401 · 403 · 503 |
| `POST` | `/internal/v1/portfolio/executions` | Scope `portfolio:write` (Order) | 201 · 200 · 400 · 401 · 403 · 409 |
| `GET` | `/actuator/health` | Pública | 200 |
| `POST` | `/dev/tokens` | Solo perfil `local` | 200 |

Errores en formato RFC 9457 (Problem Details) con un campo `code`:

| `code` | HTTP | Cuándo |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Sin token o token inválido |
| `FORBIDDEN` | 403 | Falta el rol `ADMIN` o el scope `portfolio:write` |
| `USER_ID_REQUIRED` | 403 | Token de servicio (sin `user_id`) en `/me` |
| `VALIDATION_ERROR`, `BAD_REQUEST` | 400 | Cuerpo o parámetros inválidos |
| `INSUFFICIENT_POSITION` | 409 | Venta mayor que la tenencia |
| `EXECUTION_CONFLICT` | 409 | `orderId` repetido con datos distintos |
| `MARKET_UNAVAILABLE` | 503 | Market caído, lento o sin algún precio |
| `SERVICE_UNAVAILABLE` | 503 | Base de datos no disponible |

Contrato completo: [`docs/openapi.yaml`](docs/openapi.yaml) y [`docs/portfolio-contract.md`](docs/portfolio-contract.md).

---

## 6. Qué se cumple del enunciado y cómo

### 6.1 Requisitos del estudiante 5

| Requisito (PDF) | Cómo se cumple | Dónde verlo |
|---|---|---|
| Mostrar símbolo, cantidad y precio promedio de adquisición | `GET /api/v1/portfolio/me` devuelve `symbol`, `quantity` y `averagePrice` de cada posición | Demo paso 1 · `PortfolioApiTest` |
| Consultar el precio actual del Market Service **o usar un mock acordado** | Estrategia `MarketPriceClient`: `HttpMarketPriceClient` llama a `GET /api/v1/market/quotes?symbols=…`; `MockMarketPriceClient` usa precios fijos. Se elige con `MARKET_CLIENT_MODE` | `market/` · `HttpMarketPriceClientTest`, `MockMarketPriceClientTest` |
| Calcular el valor actual de cada posición y del portafolio | `marketValue` por posición y `totals.marketValue` | `PortfolioCalculator` · demo paso 1 |
| Calcular la ganancia o pérdida no realizada y el % de rendimiento | `unrealizedPnL` y `returnPercent`, por posición y en `totals` (ponderado por el dinero invertido) | `PortfolioCalculatorTest` · demo paso 2 |
| Resumen ordenado por valor de posición | `positions` ordenadas por `marketValue` descendente (empate: por símbolo), con `weightPercent` | `portfolioTotalsAndOrderByMarketValue`, `equalValuesAreOrderedBySymbol` |
| Pruebas de los cálculos | `PortfolioCalculatorTest` (aislada, sin Docker) y `PortfolioApiTest` (de punta a punta con precios controlados) | §4 |

### 6.2 Integración con otros módulos

| Contrato | Cómo se cumple |
|---|---|
| **Order → Portfolio** (PDF §4): registrar ejecuciones | `POST /internal/v1/portfolio/executions` con `orderId, userId, side, symbol, quantity, executionPrice`. Actualiza cantidad y precio promedio. Idempotente por `orderId`. Solo acepta tokens con scope `portfolio:write` |
| **Portfolio → Market**: precio actual | Una sola llamada con todos los símbolos, reenviando el JWT del usuario, con tiempo máximo. Si algo falla: 503, nunca un resultado parcial |
| **User → Portfolio**: identidad | El `user_id` y los `roles` salen del JWT, con las mismas reglas que User y Market |

### 6.3 Escenarios de calidad

| Escenario | Comportamiento |
|---|---|
| Evento duplicado | El segundo envío del mismo `orderId` responde 200, `applied: false`, y no cambia nada. Probado también con 16 copias simultáneas |
| Usuario sin permiso | Un inversionista solo ve su portafolio (403 en el de otro); la ruta interna exige el scope de Order |
| Servicio externo no disponible | Market caído o lento → `503 MARKET_UNAVAILABLE`, sin precios inventados. El registro de ejecuciones sigue funcionando |
| Operación incompleta | Una venta imposible se revierte entera, incluido el registro del `orderId` (409, sin cambios) |
| Concurrencia | Dos ejecuciones del mismo usuario y símbolo se aplican en serie (bloqueo de fila), el promedio nunca se calcula sobre datos viejos |

### 6.4 Mejora secundaria (una, según las reglas)

Un `ADMIN` puede consultar el portafolio de cualquier usuario con `GET /api/v1/portfolio/users/{userId}`. Un
inversionista recibe 403. Pruebas: `adminCanQueryAnyUsersPortfolio`, `investorCannotQueryAnotherUsersPortfolio`.

### 6.5 Pendientes de acordar con el equipo

- Que Order llame a `POST /internal/v1/portfolio/executions` con un token de scope `portfolio:write` (o que el equipo
  elija un bus de eventos).
- Si habrá ejecuciones parciales: la clave de idempotencia tendría que ser un `executionId`.
- Nombre definitivo del claim de roles (`ROLES_CLAIM`, por defecto `roles`).
- El gateway no debe exponer `/internal/**`.

---

## 7. Cómo se calcula el rendimiento

```
costBasis     = quantity × averagePrice            (lo que costó la posición)
marketValue   = quantity × currentPrice            (lo que vale hoy)
unrealizedPnL = marketValue − costBasis            (ganancia o pérdida no realizada)
returnPercent = unrealizedPnL / costBasis × 100
weightPercent = marketValue / Σ marketValue × 100  (peso dentro del portafolio)
Total:  returnPercent = Σ unrealizedPnL / Σ costBasis × 100
```

- Importes y porcentajes con 2 decimales (HALF_UP). La ganancia y el porcentaje se calculan sobre importes ya
  redondeados, así las cifras mostradas cuadran entre sí.
- Precio promedio tras una compra: `(q₁·p₁ + q₂·p₂) / (q₁ + q₂)`, guardado con 4 decimales. Una venta solo reduce la
  cantidad, no cambia el promedio.

**Ejemplo con Ana** (AAPL 190, MSFT 410, TSLA 220):

| Símbolo | Cantidad | Promedio | Precio actual | Costo | Valor actual | P&L | Rendimiento | Peso |
|---|---|---|---|---|---|---|---|---|
| AAPL | 10 | 180.00 | 190.00 | 1800.00 | 1900.00 | +100.00 | 5.56 % | 49.74 % |
| TSLA | 5 | 250.00 | 220.00 | 1250.00 | 1100.00 | −150.00 | −12.00 % | 28.80 % |
| MSFT | 2 | 400.00 | 410.00 | 800.00 | 820.00 | +20.00 | 2.50 % | 21.47 % |
| **Total** | | | | **3850.00** | **3820.00** | **−30.00** | **−0.78 %** | 100 % |

El promedio simple de los rendimientos (5.56, −12.00, 2.50) daría −1.31 %. Lo correcto es ponderar por el dinero
invertido: −30 / 3850 = **−0.78 %**.

---

## 8. Decisiones de arquitectura

**El cálculo es una función pura, el precio es una estrategia y el registro de ejecuciones es idempotente y
transaccional.**

| Decisión | Por qué |
|---|---|
| `PortfolioCalculator` sin Spring ni base de datos | Se prueba aislado con cuentas hechas a mano; el controlador solo arma la respuesta |
| `MarketPriceClient` como estrategia (`http` / `mock`) | El módulo se demuestra por separado, como pide el PDF, sin tocar el dominio |
| Una sola llamada a Market por consulta, con timeout | Menos latencia; si falla, 503 en lugar de datos parciales o inventados. No se mantiene una transacción abierta mientras se espera a Market |
| `INSERT … ON CONFLICT (order_id) DO NOTHING` en la misma transacción | Idempotencia: un reintento no se aplica dos veces; si la operación falla, se revierte también el registro del `orderId` |
| `SELECT … FOR UPDATE` y `@Version` en la posición | Ejecuciones concurrentes del mismo usuario y símbolo se aplican en serie |
| Mismas convenciones que User y Market | Java 21, Spring Boot 3.5.6, PostgreSQL 16, Flyway, OAuth2 Resource Server, RFC 9457 |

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

Estructura del código:

```
src/main/java/com/stockmarket/portfolioservice/
├── portfolio/   PortfolioCalculator (cálculo puro), Position, PortfolioService, PortfolioController
├── execution/   Contrato Order → Portfolio: ExecutionService (idempotente), ExecutionController
├── market/      MarketPriceClient: HttpMarketPriceClient y MockMarketPriceClient
├── security/    Resource Server, roles, userId desde el JWT
├── error/       Problem Details con code
└── dev/         /dev/tokens y datos de prueba (solo local)
```

---

## 9. Solución de problemas

| Síntoma | Causa probable | Solución |
|---|---|---|
| `GET /portfolio/me` responde 503 `MARKET_UNAVAILABLE` | Modo `http` sin Market Service en `:8082` | Arranque con `MARKET_CLIENT_MODE=mock` o levante el Market Service |
| El servicio no arranca: `Connection refused` a `localhost:5435` | PostgreSQL no está arriba | `docker compose up -d --wait`, o defina `DB_URL` hacia su PostgreSQL nativo |
| `.\mvnw.cmd test` falla con "Could not find a valid Docker environment" | Docker no está en ejecución | Inicie Docker Desktop o ejecute solo las pruebas sin Docker |
| `/dev/tokens` responde 404 | No se activó el perfil `local` | Añada `"-Dspring-boot.run.profiles=local"` |
| 401 con un token válido de otro servicio | Distinto `JWT_SECRET`, `iss` o `aud` | Use los valores por defecto de `local` en todos los servicios |
| Puerto 8084 ocupado | Otra instancia en marcha | Deténgala o cambie `SERVER_PORT` |
| `demo.sh` no se ejecuta en PowerShell | Es un script de bash | Ejecútelo desde Git Bash o use los comandos de §5.2 |

---

## 10. Guion de presentación

Duración aproximada: 6–8 minutos. Antes de empezar: PostgreSQL arriba, Portfolio arrancado con
`MARKET_CLIENT_MODE=mock` (o con el Market Service si quiere mostrar el recálculo) y una terminal de Git Bash abierta
en `portfolio-service/`.

**1. Qué es (30 s)**

> "Soy el estudiante 5 y mi módulo es el Portfolio Service. Responde a una pregunta: ¿cuánto vale hoy lo que tengo y
> cuánto he ganado o perdido? Para cada usuario guarda sus posiciones (símbolo, cantidad y precio promedio de compra),
> consulta el precio actual en el Market Service y calcula el valor, la ganancia o pérdida no realizada y el
> rendimiento, por posición y en total."

**2. Cómo encaja en el sistema (45 s)**

> "Tiene dos entradas. La primera es para el usuario: `GET /api/v1/portfolio/me`, que identifica al usuario por el
> `user_id` del JWT. La segunda es interna, para Order: cuando se ejecuta una orden, Order llama a
> `POST /internal/v1/portfolio/executions` y Portfolio actualiza la posición. Solo la acepta con un token de servicio
> con el scope `portfolio:write`. Y tiene una dependencia: el Market Service, del que obtiene los precios con una sola
> llamada. Para poder demostrarlo por separado, como pide el enunciado, el precio es una estrategia: con
> `MARKET_CLIENT_MODE=mock` usa precios fijos acordados sin cambiar nada del dominio."

**3. Demo: el portafolio (1 min 30 s)** — ejecutar `./scripts/demo.sh`, pasos 1 y 2.

> "Este es el portafolio de Ana. Para cada posición se ve el símbolo, la cantidad, el precio promedio, el precio
> actual, lo que costó, lo que vale hoy, la ganancia o pérdida y el porcentaje. Está ordenado por valor de posición, y
> el peso dice qué parte del portafolio representa cada una. AAPL: compró 10 a 180, hoy vale 190; costó 1800, vale 1900,
> gana 100, un 5.56 %. TSLA pierde 12 %. En total el portafolio pierde 30 dólares sobre 3850 invertidos: −0.78 %. Un
> detalle importante: no es el promedio de los porcentajes, que daría −1.31 %. El rendimiento se pondera por el dinero
> invertido, que es lo que de verdad pasó con el dinero de Ana."

*(Si el Market Service está arriba, paso 3:)*

> "Ahora cambio el precio de AAPL a 200 en el Market Service y vuelvo a consultar: AAPL sube a 11.11 % y el portafolio
> pasa a ganar 1.82 %. Portfolio no guarda precios, siempre usa el actual."

**4. Demo: contrato con Order (1 min 30 s)** — paso 4.

> "Ahora simulo a Order con un usuario nuevo. Compra 10 AAPL a 180: se crea la posición. Compra otros 10 a 200: el
> precio promedio queda en 190, que es el promedio ponderado. Ahora el caso clave del enunciado, el evento duplicado:
> Order reenvía la misma ejecución, con el mismo `orderId`. Portfolio responde 200 con `applied: false` y la cantidad
> sigue en 20: no se aplica dos veces. Vende 5: quedan 15 y el promedio no cambia, porque vender no cambia lo que costó
> lo que queda. Y si intenta vender 100, más de lo que tiene, responde 409 y no cambia nada."

**5. Demo: seguridad (45 s)** — paso 5.

> "Sin token: 401. Bruno intenta ver el portafolio de Ana: 403. Ana intenta usar la ruta interna de Order para
> regalarse acciones: 403, porque le falta el scope. Y como mejora secundaria, un administrador sí puede consultar el
> portafolio de cualquier usuario."

**6. Fallo controlado (30 s, opcional)** — con Portfolio en modo `http`, detener el Market Service y ejecutar
`./scripts/demo.sh caida`.

> "Si el Market Service se cae, Portfolio no inventa precios ni devuelve un portafolio a medias: responde 503
> `MARKET_UNAVAILABLE`. Y el registro de ejecuciones sigue funcionando, porque no depende de Market."

**7. Decisiones de arquitectura (1 min)**

> "Tres decisiones. Primera: el cálculo es una función pura, `PortfolioCalculator`, sin Spring ni base de datos, así
> que se prueba con cuentas hechas a mano. Segunda: el precio es una estrategia, HTTP o mock, que permite demostrar el
> módulo aislado. Tercera: el registro de ejecuciones es idempotente y transaccional. El `orderId` se inserta con
> `ON CONFLICT DO NOTHING` en la misma transacción que actualiza la posición: si ya existía, es un reintento; si la
> operación falla, se revierte todo, incluido el `orderId`. Y la fila de la posición se bloquea con `FOR UPDATE`, así
> dos ejecuciones simultáneas del mismo símbolo no calculan el promedio sobre un dato viejo."

**8. Pruebas y cierre (45 s)** — mostrar la salida de `.\mvnw.cmd test`.

> "Las pruebas cubren los cálculos de forma aislada y el servicio de punta a punta con PostgreSQL real en
> Testcontainers. Incluyen los escenarios del enunciado: evento duplicado, también con 16 copias enviadas al mismo
> tiempo, de las que solo una se aplica; usuario sin permiso; y Market Service caído. El contrato está documentado en
> OpenAPI y una prueba verifica que coincide con las rutas implementadas. En resumen: el módulo muestra el valor y el
> rendimiento del portafolio, se integra con Order y Market por contratos claros, y se comporta bien cuando algo falla."
