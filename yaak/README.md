# Pruebas manuales con Yaak — StockMarket 2.0

Hay dos archivos con las mismas **71 peticiones** en 7 carpetas: salud, más una carpeta por servicio. Cada carpeta
incluye el flujo feliz y los casos de error 400/401/403/404/409.

| Archivo | Formato | Cuándo usarlo |
|---|---|---|
| `stockmarket.yaak.json` | Nativo de Yaak | **Recomendado.** Trae las URLs locales y los tokens e IDs ya encadenados a las respuestas |
| `stockmarket.postman_collection.json` | Postman v2.1 | Alternativa (o para Postman). Trae URLs y variables, pero los tokens hay que encadenarlos a mano (sección 3) |

## 1. Requisitos

1. Yaak instalado (https://yaak.app).
2. El sistema completo levantado desde la raíz del repositorio:

   ```bash
   docker compose up --build -d
   docker compose ps        # los 6 servicios deben quedar "healthy"
   ```

## 2. Importar

1. Si ya importó una versión anterior de esta colección, bórrela primero (menú del workspace → **Delete**). Las
   versiones anteriores tenían las URLs vacías.
2. En Yaak, abra el menú del workspace (arriba a la izquierda) y elija **Import**.
3. Seleccione `yaak/stockmarket.yaak.json`.
4. Se crea el workspace **StockMarket 2.0 — 6 servicios** con las carpetas `0 · Salud` … `6 · Analytics & Notification`.
   Cada petición ya muestra su URL, por ejemplo `${[user_url]}/api/v1/auth/register` (la variable aparece como etiqueta).
5. Abra el editor de entornos (**Global Variables**). Verá:

| Variable | Valor | Para qué |
|---|---|---|
| `user_url` … `analytics_url` | `http://localhost:8081` … `:8086` | URL de cada servicio |
| `ana_email`, `bruno_email`, `password` | `ana@stockmarket.test`, `bruno@stockmarket.test`, `Secreta123` | Usuarios de prueba |
| `admin_email`, `admin_password` | `admin@stockmarket.test`, `Admin12345` | Admin inicial del docker-compose (`ADMIN_EMAIL`/`ADMIN_PASSWORD`) |
| `order_service_secret` | `dev-order-service-secret` | Secreto del cliente `order-service` (`ORDER_SERVICE_CLIENT_SECRET`) |
| `ana_token`, `bruno_token`, `admin_token`, `service_token` | función `response.body.path` | Toman `access_token` de los logins 1.04, 1.05, 1.06 y 1.15 |
| `ana_id`, `bruno_id` | función `response.body.path` | Toman `userId` de 1.04 y 1.05 |
| `order_id`, `sell_order_id`, `alert_id` | función `response.body.path` | Toman `id`/`alertId` de 4.01, 4.08 y 2.08 |

Si cambió algún valor en su `.env` (admin, secretos), cámbielo aquí también.

## 3. Cómo funcionan los tokens e IDs encadenados

Las variables de token llaman al login correspondiente **solas**, cuando hace falta. Si envía `1.08 Mi perfil` sin
haber hecho login, Yaak ejecuta primero `1.04 Login Ana` y usa su `access_token`. Después de 50 minutos repite el login
(10 minutos para el token de servicio), antes de que el token caduque.

Los IDs de órdenes y alertas (`order_id`, `sell_order_id`, `alert_id`) **no** crean nada por su cuenta: leen la última
respuesta de 4.01, 4.08 y 2.08. Ejecute esas peticiones antes de las que usan el ID.

Para verlo o cambiarlo, haga clic en el valor de la variable: se abre la función **Response → Body Path** con la
petición, el JSONPath y el comportamiento de envío.

**Si importó el archivo Postman** (o los tokens aparecen vacíos), configure cada variable a mano. Haga clic en su
valor, escriba `response`, elija **Response → Body Path** y llene:

| Variable | Request | JSONPath | Sending Behavior |
|---|---|---|---|
| `ana_token` | 1.04 Login Ana | `$.access_token` | When expired, TTL 3000 |
| `ana_id` | 1.04 Login Ana | `$.userId` | When no responses |
| `bruno_token` | 1.05 Login Bruno | `$.access_token` | When expired, TTL 3000 |
| `bruno_id` | 1.05 Login Bruno | `$.userId` | When no responses |
| `admin_token` | 1.06 Login Admin | `$.access_token` | When expired, TTL 3000 |
| `service_token` | 1.15 Token de servicio de Order | `$.access_token` | When expired, TTL 600 |
| `alert_id` | 2.08 Bruno crea alerta | `$.alertId` | Never |
| `order_id` | 4.01 Comprar 2 AAPL | `$.id` | Never |
| `sell_order_id` | 4.08 Vender 2 AAPL | `$.id` | Never |

También puede copiarlos a mano: ejecute el login, copie `access_token` de la respuesta y péguelo como valor.

## 4. Guion de prueba (en orden)

Ejecute las peticiones en este orden. La columna "Esperado" dice qué debe ver.

### 0 · Salud

| Petición | Esperado |
|---|---|
| `user UP` … `analytics UP` | 200 `{"status":"UP"}` en los 6 |

### 1 · User Service (Estudiante 1: JWT, roles, datos privados)

| Petición | Esperado |
|---|---|
| 1.01 / 1.02 Registrar Ana y Bruno | 201, `role: INVERSIONISTA`. User **abre su cartera en Wallet** en el mismo paso. Si repite: 409 `EMAIL_ALREADY_REGISTERED` (siga) |
| 1.03 Registro inválido | 400 `VALIDATION_ERROR` con la lista de campos |
| 1.04 / 1.05 Login | 200 con `access_token` (JWT RS256), `userId`, `role` |
| 1.06 Login Admin | 200, `role: ADMIN` |
| 1.07 Contraseña incorrecta | 401 |
| 1.08 – 1.09 Datos propios | 200 |
| 1.10 Datos de Ana con token de Bruno | **403**: un usuario no ve los datos privados de otro |
| 1.11 Datos de Ana como ADMIN | 200 |
| 1.12 Sin token | 401 |
| 1.13 / 1.14 `/admin/users` | ADMIN 200 · INVERSIONISTA 403 |
| 1.15 Token de servicio | 200, `scope: wallet:write portfolio:write market:events:read` |
| 1.16 / 1.17 | 401 `INVALID_CLIENT` · 403 `INVALID_SCOPE` |
| 1.18 Token de servicio en `/admin` | 403: un token de servicio no es un usuario |
| 1.19 JWKS | Clave pública RSA (`kty: RSA`) con la que los otros 5 servicios validan los JWT |

Para ver qué lleva el token, pegue `access_token` en https://jwt.io. Tiene `iss`, `aud`, `sub`, `user_id`,
`roles` y `exp`.

### 2 · Market Service (Estudiante 2)

| Petición | Esperado |
|---|---|
| 2.01 / 2.02 Catálogo y cotización | 200 |
| 2.04 Pausar simulador | 200 `running: false`. **Hágalo antes de Order** para que los precios no cambien solos |
| 2.05 AAPL = 100.00 | 200 |
| 2.06 Fijar precio como INVERSIONISTA | 403 |
| 2.07, 2.08, 2.10 | MSFT = 300 → Bruno crea alerta `≥ 310` (201) → MSFT = 315 dispara la alerta |
| 2.11 Feed interno con token de usuario | 403: solo servicios con `market:events:read` |
| 2.12 Reanudar simulador | Al terminar |

### 3 · Wallet (Estudiante 4)

| Petición | Esperado |
|---|---|
| 3.01 Mi cartera | `available: 100000.0`, `reserved: 0.0` (saldo inicial al abrir la cuenta) |
| 3.04 Cartera de Ana con token de Bruno | 403 |
| 3.06 Ruta interna con token de usuario | 403: solo Order (scope `wallet:write`) mueve dinero |

### 4 · Order (Estudiante 3: saga con Wallet y Portfolio)

Requiere 2.04 y 2.05 (simulador pausado y AAPL = 100). Después de cambiar un precio **espere 2-3 segundos**: Order
lee el feed de Market cada 2 s. Si crea la compra antes, Order todavía usa el precio anterior.

| Petición | Esperado | Qué pasó por dentro |
|---|---|---|
| 4.01 Comprar 2 AAPL LIMIT 90 | 201 `PENDING`, `reservedAmount: 180` | Order → Wallet: reserva 180.00 (vea 3.01: `reserved: 180.0`) |
| 4.02 Repetir | 200, cabecera `Idempotency-Replayed: true`, mismo `id` | No reserva dos veces |
| 4.03 Misma clave, otros datos | 409 `IDEMPOTENCY_CONFLICT` | |
| 4.05 AAPL = 85.00 | 200 | Market → Order (feed, ≤2 s) |
| 4.06 Consultar | `EXECUTED`, `executionPrice: 85.00` | Wallet cobra 170 y libera 10; Portfolio suma 2 AAPL |
| 4.08 Vender 2 LIMIT 120 | 201 `PENDING` | Order → Portfolio: reserva 2 títulos |
| 4.09 Vender 1 más | 409 `INSUFFICIENT_POSITION` | Los 2 títulos ya están reservados |
| 4.10 Cancelar venta | 200 `CANCELLED` | Portfolio libera la reserva |
| 4.11 Cancelar EXECUTED | 409 `ORDER_NOT_PENDING` | |
| 4.12 Bruno sin saldo | 409 `INSUFFICIENT_FUNDS`, orden `REJECTED` | Wallet rechazó la reserva |
| 4.13 Orden de Ana vista por Bruno | 404 | |
| 4.14 MARKET | 201 `EXECUTED` al precio actual | |
| 4.15 / 4.16 | 400 `IDEMPOTENCY_KEY_REQUIRED` · 400 `UNKNOWN_SYMBOL` | |
| 4.17 / 4.18 | 401 · 403 | |

Si 4.01 responde **400 `UNKNOWN_SYMBOL`** justo al arrancar, espere unos segundos: Order todavía no leyó el
catálogo de precios de Market. Las `Idempotency-Key` son fijas: para crear **otra** orden igual, cambie la clave
(`ana-compra-002`).

### 5 · Portfolio (Estudiante 5)

| Petición | Esperado |
|---|---|
| 5.01 Mi portafolio | AAPL `quantity: 2` (3 si hizo 4.14), `averagePrice`, valorado con el precio de Market |
| 5.02 / 5.03 Portafolio de Ana | ADMIN 200 · Bruno 403 |
| 5.04 Reserva de la venta | 200 `status: RELEASED` (con `service_token` de 1.15) |
| 5.05 Ruta interna con token de usuario | 403 |

### 6 · Analytics & Notification (Estudiante 6)

| Petición | Esperado |
|---|---|
| 6.01 Notificaciones de Ana | Una `ORDER_EXECUTED` por cada orden ejecutada (Order → Analytics, ≤3 s) |
| 6.02 Notificaciones de Bruno | `PRICE_ALERT` de MSFT (Market → Analytics) |
| 6.03 Resumen | Totales de compras/ventas y ranking (incluye el histórico CSV) |
| 6.04 / 6.05 | 401 · 403 |

## 5. Seguir una petición en los logs

Agregue la cabecera `X-Correlation-ID: prueba-001` a una petición (por ejemplo 4.01). Luego, en una terminal:

```bash
docker compose logs order-service wallet-service user-service | grep prueba-001
```

PowerShell:

```powershell
docker compose logs order-service wallet-service user-service | Select-String prueba-001
```

Verá la petición entrando a Order y las llamadas que Order hizo a User (token) y a Wallet (reserva), todas con el
mismo id. Más detalle en el [README raíz](../README.md#ver-las-peticiones-en-consola).

## 6. Prueba automática equivalente

`scripts/e2e.py` ejecuta este mismo guion de punta a punta y dice PASS/FALLÓ en cada paso:

```bash
py scripts/e2e.py          # Windows
python3 scripts/e2e.py     # Linux / macOS
```
