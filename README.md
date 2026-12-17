# StockMarket 2.0

Proyecto académico de Arquitectura del Software: 6 microservicios que **se consumen entre sí**, cada uno con su
propia base de datos. Solo precios, saldos y posiciones simulados; sin dinero real ni servicios financieros externos.

| Servicio | Estudiante | Puerto | Base de datos (puerto local) | Documentación |
|---|---|---|---|---|
| User Service | 1 · JWT, roles, datos privados | 8081 | PostgreSQL `user_service` (5433) | [README](user-service/README.md) |
| Market Service | 2 · catálogo, precios, alertas | 8082 | PostgreSQL `market_service` (5434) | [README](market-service/README.md) |
| Order Service | 3 · órdenes y saga | 8083 | PostgreSQL `order_service` (5437) | [README](order-service/README.md) · [contratos](order-service/docs/contracts.md) |
| Portfolio Service | 5 · posiciones | 8084 | PostgreSQL `portfolio_service` (5435) | [README](portfolio-service/README.md) |
| Wallet Service | 4 · saldo y reservas (Python) | 8085 | SQLite (volumen `wallet-data`) | [README](wallet-service/README.md) |
| Analytics & Notification | 6 · resumen y notificaciones | 8086 | PostgreSQL `analytics_service` (5436) | [README](analytics-notification-service/README.md) |

Ningún servicio lee la base de datos de otro: todo pasa por HTTP con JWT.

## Cómo se conectan

```
                         ┌──────────── JWKS (RS256) ────────────┐
                         ▼                                       │
 Cliente ──JWT──▶ User Service ──token servicio──▶ Wallet        │  todos validan los JWT con la
                    │  (registro abre la cartera)                │  clave pública de User Service
                    │ emite tokens de servicio                   │
                    ▼                                            │
 Cliente ──JWT──▶ Order Service ──reservar/liquidar dinero──▶ Wallet
                    │  ──reservar/liquidar títulos──▶ Portfolio ──precios──▶ Market
                    ◀──── lee feed PRICE_UPDATED ──── Market
                    │
 Analytics ◀── lee outbox OrderExecuted ── Order
 Analytics ◀── lee feed PRICE_ALERT_TRIGGERED ── Market
```

| Integración | Contrato | Autenticación |
|---|---|---|
| User → Wallet | `PUT /internal/v1/wallet/accounts/{userId}` al registrarse | token de servicio `wallet:write` (firmado por User) |
| Order → User | `POST /api/v1/auth/service-token` (client credentials) | `ORDER_SERVICE_CLIENT_SECRET` |
| Order → Wallet | `POST /internal/v1/wallet/order-updates` (PENDING/EXECUTED/CANCELLED) | `wallet:write` |
| Order → Portfolio | `POST /internal/v1/portfolio/reservations`, `…/release`, `/executions` | `portfolio:write` |
| Market → Order | Order lee `GET /internal/v1/market/events?type=PRICE_UPDATED` | `market:events:read` |
| Portfolio → Market | `GET /api/v1/market/quotes` para valorar | JWT del usuario |
| Order → Analytics | Analytics lee `GET /internal/v1/events` | `orders:events:read` |
| Market → Analytics | Analytics lee `GET /internal/v1/market/events?type=PRICE_ALERT_TRIGGERED` | `market:events:read` |

Los consumidores **consultan** el feed del productor y guardan su propio cursor, en vez de esperar un push: si un
servicio se cae, al volver procesa lo pendiente. Cada evento tiene un `eventId` único y el consumidor lo deduplica.
Order coordina la compraventa como una **saga**. Primero reserva el dinero o los títulos. Cuando el precio se
alcanza, liquida. Si algo falla, libera lo reservado o reintenta. Detalle en
[order-service/docs/architecture.md](order-service/docs/architecture.md).

## Configuración de Docker

### 1. Docker Desktop

| Ajuste | Valor recomendado | Por qué |
|---|---|---|
| Motor | WSL 2 (Windows) | Por defecto en Docker Desktop actual |
| Memoria | **4 GB mínimo, 6 GB recomendado** (con WSL 2 se ajusta en `%UserProfile%\.wslconfig`: `[wsl2]` `memory=6GB`) | Medido: ~1,9 GB en reposo (5 JVM de 230-350 MB, 5 PostgreSQL de ~50 MB, Wallet ~50 MB); la compilación inicial pide más |
| CPU | 4 o más | La primera compilación Maven de 5 imágenes es lo más pesado |
| Disco | ~6 GB libres | Imágenes finales ~1,8 GB, más las imágenes base de Maven/JDK y la caché de compilación |
| Docker Compose | v2.20 o superior (`docker compose version`) | Usa `depends_on: condition` y `--wait` |

No se necesita JDK, Maven ni Python en el equipo: todo compila dentro de Docker. Sí se necesita Python para
`scripts/e2e.py`, que es opcional.

### 2. Puertos libres

El sistema publica en `127.0.0.1` los puertos **8081-8086** y **5433-5437**. Si antes levantó un servicio con su
propio `docker-compose.yml` (por ejemplo `user-service/`), deténgalo, porque usa los mismos puertos:

```bash
cd user-service && docker compose down && cd ..      # repita en cada carpeta que haya levantado
docker ps                                             # no debe quedar nada en 8081-8086 / 5433-5437
```

### 3. Variables (opcional)

`docker-compose.yml` trae valores **ficticios** de desarrollo y funciona sin configurar nada. Para cambiar el
administrador inicial, los secretos de los clientes de servicio o las contraseñas de las bases:

```bash
cp .env.example .env      # PowerShell: Copy-Item .env.example .env
```

`.env` está en `.gitignore`. La clave privada RSA del JWT **no** está en el repositorio. La genera el contenedor
`jwt-keygen` la primera vez dentro del volumen `jwt-keys`, y solo User Service la monta, en modo lectura.

## Levantar el sistema

```bash
docker compose up --build -d     # primera vez: 5-10 min compilando
docker compose ps                # esperar a que los 6 servicios digan (healthy)
py scripts/e2e.py                # prueba de extremo a extremo (python3 en Linux/macOS)
```

| Acción | Comando |
|---|---|
| Ver estado | `docker compose ps` |
| Reconstruir un servicio tras cambiar su código | `docker compose up --build -d order-service` |
| Detener (conserva datos) | `docker compose down` |
| Detener y **borrar todos los datos** (usuarios, saldos, clave JWT) | `docker compose down -v` |
| Entrar a una base | `docker compose exec order-db psql -U order_service -d order_service` |

Modo integración (no `local`):

- JWT RS256 firmados por User Service. Los demás servicios usan `http://user-service:8081/.well-known/jwks.json`.
- No hay `/dev/tokens` ni datos de prueba sembrados. Los usuarios se registran por la API y el administrador inicial
  sale de `ADMIN_EMAIL`/`ADMIN_PASSWORD` (por defecto `admin@stockmarket.test` / `Admin12345`).
- Al registrarse, cada usuario recibe una cartera con `WALLET_INITIAL_BALANCE` (100 000.00).
- El simulador de Market mueve los precios cada 5 s. Para pruebas controladas, el admin lo pausa
  (`PUT /api/v1/market/admin/simulator {"running": false}`).

## Probar

- **Yaak**: colección con 71 peticiones y guion paso a paso en [yaak/README.md](yaak/README.md).
- **Automático**: `py scripts/e2e.py` recorre los 6 servicios y responde PASS o FALLÓ en cada comprobación.
- **Pruebas de cada servicio** (no necesitan el compose; User, Portfolio y Analytics usan Testcontainers, así que
  Docker debe estar encendido):

  ```bash
  cd user-service && ./mvnw verify          # igual en market-, order-, portfolio-, analytics-notification-service
  cd wallet-service && python -m pytest
  ```

## Ver las peticiones en consola

Cada servicio escribe una línea por petición recibida (`HTTP IN`) y otra por cada llamada que hace a otro servicio
(`HTTP OUT`), con el correlation id `[cid:…]` de la petición original:

```
order-service-1   | 2026-12-16T21:09:45.550Z  INFO [cid:prueba-001] 1 --- [order-service] [nio-8083-exec-7] http : HTTP OUT [wallet] POST http://wallet-service:8085/internal/v1/wallet/order-updates -> 201 (9 ms)
order-service-1   | 2026-12-16T21:09:45.558Z  INFO [cid:prueba-001] 1 --- [order-service] [nio-8083-exec-7] http : HTTP IN  POST /api/v1/orders -> 201 (28 ms)
wallet-service-1  | 21:09:45 wallet [prueba-001] POST /internal/v1/wallet/order-updates -> 201 (6 ms)
portfolio-service-1 | 2026-12-16T21:09:47.929Z  INFO [cid:prueba-001] 1 --- [portfolio-service] [nio-8084-exec-7] http : HTTP OUT [market] GET http://market-service:8082/api/v1/market/quotes?symbols=AAPL -> 200 (65 ms)
```

La línea `HTTP OUT` aparece **antes** que su `HTTP IN`, porque el `HTTP IN` se escribe al terminar la petición.

| Qué quiere ver | Comando |
|---|---|
| Todos los servicios en vivo | `docker compose logs -f` |
| Uno solo | `docker compose logs -f order-service` (o `user-service`, `market-service`, `portfolio-service`, `wallet-service`, `analytics-service`) |
| Solo el tráfico HTTP | `docker compose logs -f \| grep "HTTP "` · PowerShell: `docker compose logs -f \| Select-String "HTTP "` |
| Lo que **sale** de un servicio hacia otros | `docker compose logs -f order-service \| grep "HTTP OUT"` |
| Una operación de punta a punta | Envíe la cabecera `X-Correlation-ID: prueba-001` y luego `docker compose logs \| grep prueba-001` |
| Las últimas 100 líneas | `docker compose logs --tail 100 order-service` |

En Docker Desktop también puede abrir **Containers → stockmarket → (servicio) → Logs**.

Qué buscar en cada servicio:

| Servicio | Recibe (`HTTP IN`) | Llama a (`HTTP OUT [destino]`) |
|---|---|---|
| user-service | registro, login, service-token, JWKS | `[wallet]` al registrar |
| market-service | cotizaciones, admin, feed interno (lecturas de Order y Analytics) | — |
| order-service | órdenes de los clientes | `[user-service]` token · `[wallet]` · `[portfolio]` · `[market]` cada 2 s (feed) |
| portfolio-service | portafolio, reservas y ejecuciones de Order | `[market]` precios para valorar |
| wallet-service | carteras, `order-updates` de Order, apertura de User | — (formato propio: `[cid] MÉTODO ruta -> estado`) |
| analytics-service | notificaciones, resumen | `[user-service]` token · `[order]` y `[market]` cada 3 s (feeds) |

Las consultas periódicas a los feeds llevan `cid` `poll-…`. Para no verlas, filtre por su correlation id o
excluya `poll-`: `grep -v "cid:poll-"`.

## Solución de problemas

| Síntoma | Causa y solución |
|---|---|
| `Bind for 127.0.0.1:8081 failed: port is already allocated` | Otro contenedor o proceso usa el puerto: ver "Puertos libres" |
| Un servicio queda `unhealthy` | `docker compose logs <servicio>`. Al arrancar, Spring dice qué variable falta |
| `POST /api/v1/orders` → 400 `UNKNOWN_SYMBOL` recién arrancado | Order todavía no leyó el catálogo de Market. Espere unos segundos |
| `POST /api/v1/auth/register` → 503 `WALLET_UNAVAILABLE` | Wallet no responde. El registro no se guarda; reintente cuando Wallet esté `healthy` |
| 401 en todos los servicios tras `docker compose down -v` | Se generó una clave JWT nueva y los tokens anteriores ya no valen. Haga login otra vez |
| La primera compilación falla descargando dependencias | Red o proxy. Repita `docker compose build`; Maven usa caché por capas |
