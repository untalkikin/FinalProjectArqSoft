# Order Service — Estudiante 3

Órdenes **LIMIT** de compra/venta y cancelación. Java 21, Spring Boot **3.5.6** (igual que User Service), JDBC, Flyway, PostgreSQL. Demo autocontenida con H2 en modo PostgreSQL y Wallet/Portfolio simulados.

## Alcance y estado real

- BUY ejecuta cuando `currentPrice <= limitPrice`; SELL cuando `currentPrice >= limitPrice`.
- Estados públicos: `PENDING`, `EXECUTED`, `CANCELLED`. No se ejecuta una orden que ya fue cancelada.
- La cotización nueva evalúa las órdenes pendientes. Si ya hay una cotización reciente favorable al crear la orden, puede ejecutarse inmediatamente.
- Conserva soporte para `MARKET`, usando una cotización simulada reciente; sin precio disponible responde 503 sin crear una operación incompleta.
- Cancelar libera la reserva una sola vez. Una orden ejecutada no se puede cancelar (409).
- Idempotencia al crear por `(user_id, Idempotency-Key)` y al recibir cotizaciones por `eventId`.
- Reserva de fondos, cargos y posiciones **son mocks** para demostrar y probar el módulo. No implementa ni reemplaza el Wallet/Portfolio de los estudiantes 4/5.
- Contrato de identidad compatible con la propuesta del repo: el UUID viene del claim `user_id`, no de `sub` ni del cuerpo HTTP. No cambia User Service.
- Hay outbox persistente consultable por HTTP, **no** conexión activa a un broker. No se asegura que otros módulos reciban eventos hasta conectar un consumidor/relay.
- Fuera de `local`/`test`, `TradingGateway` responde 503: los adaptadores reales no están acordados ni implementados. No se inventan endpoints del equipo.

## Ejecutar sin Docker (la opción más simple)

Requiere **JDK 21**; Maven viene incluido. Desde `order-service/`:

```bash
./mvnw verify
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

Windows PowerShell:

```powershell
.\mvnw.cmd verify
$env:SPRING_PROFILES_ACTIVE = "local"
.\mvnw.cmd spring-boot:run
```

API: `http://127.0.0.1:8083`. Salud: `GET /actuator/health`. En este modo la BD está en memoria: **reiniciar elimina los datos de demo**. No modifica la BD del User Service. El perfil local escucha solo en localhost por defecto.

También puedes arrancar el JAR después de `verify`:

```bash
java -jar target/order-service-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

## Demo automática y evidencia

Con el servidor funcionando, en otra terminal desde `order-service/`:

```bash
python3 scripts/demo.py
```

Usa solo la biblioteca estándar de Python. Obtiene tokens ficticios sin imprimirlos, elige un símbolo de prueba único y comprueba:

1. Precio 100; compra limitada de 2 acciones a 90: `PENDING`, reserva 180.
2. Repetición de la solicitud: mismo ID, sin reserva duplicada.
3. Precio 85: `EXECUTED`, cargo 170, devuelve 10 del excedente de reserva y suma 2 acciones en el Portfolio simulado.
4. Repetición del evento: no cobra ni suma acciones de nuevo.
5. Otra orden a 80: permanece pendiente; cancelarla restaura la reserva y devuelve `CANCELLED`.
6. Sin JWT: 401; sin scope de cotizaciones: 403; acceso a orden ajena: 404.

Imprime JSON con `result: PASS` y las comprobaciones. [Evidencia de ejecución](docs/evidence.md). La demo usa fondos ficticios de Ana; si los agotas mediante muchas repeticiones, reinicia la instancia H2 de prueba o usa otra instancia desechable. No hay reset destructivo automático.

## PostgreSQL persistente con Docker (opcional)

```bash
docker compose up --build -d
python3 scripts/demo.py
docker compose stop
```

El Compose usa PostgreSQL 16, crea su propio volumen `order-db-data` y publica solo el puerto HTTP 8083 en localhost. Los datos sobreviven a `stop`. No hace falta un JDK local si compilas con Docker. No uses `down -v` salvo que quieras borrar expresamente la demo.

**Credenciales y tokens locales son públicos y ficticios**. El emisor `/dev/tokens` acepta cualquier identidad/scope para pruebas; no debe exponerse a Internet ni usarse con datos reales.

## Endpoints

Todos salvo salud y emisión de tokens locales requieren Bearer JWT.

| Método y ruta | Función / permiso |
|---|---|
| `POST /api/v1/orders` | Crear LIMIT o MARKET, `Idempotency-Key` obligatorio |
| `GET /api/v1/orders?limit=50&offset=0` | Listar solo órdenes propias; máximo 100 por página |
| `GET /api/v1/orders/{id}` | Consultar orden propia |
| `POST /api/v1/orders/{id}/cancel` | Cancelar pendiente; repetir devuelve la cancelada sin liberar de nuevo |
| `POST /internal/v1/quotes` | Cotización de Market; scope **propuesto** `market:publish` |
| `GET /internal/v1/events?after=0&limit=50` | Leer outbox; scope **propuesto** `orders:events:read` |
| `POST /dev/tokens?userId=…&scope=…` | **Solo local/test**, token sintético |
| `GET /dev/wallet` | **Solo local/test**, saldo/reserva del usuario autenticado |
| `GET /dev/portfolio` | **Solo local/test**, posiciones/reserva de títulos del usuario |

### Ejemplo manual (bash; Python solo extrae el token)

```bash
TOKEN=$(curl -fsS -X POST http://127.0.0.1:8083/dev/tokens | python3 -c 'import sys,json; print(json.load(sys.stdin)["access_token"])')

curl -i -X POST http://127.0.0.1:8083/api/v1/orders \
  -H "Authorization: Bearer $TOKEN" \
  -H "Idempotency-Key: compra-demo-001" \
  -H "Content-Type: application/json" \
  -d '{"side":"BUY","type":"LIMIT","symbol":"AAPL","quantity":2,"limitPrice":90}'
```

Nueva orden: 201 con `Location`. Reintento idéntico: 200 con `Idempotency-Replayed: true`. Misma clave y datos diferentes: 409. Ver [contratos y ejemplos de eventos](docs/contracts.md).

## Validaciones y errores

- Símbolo: 1–10 caracteres, inicia con letra; admite letras, números, punto y guion, se guarda en mayúsculas. El catálogo del Market real está pendiente de conectar; la demo admite símbolos sintéticos.
- Cantidad: entero entre 1 y 1 000 000 (no acciones fraccionarias en este alcance).
- Precio: positivo, máximo 9 enteros y 6 decimales. `BigDecimal`/`NUMERIC`, no `double`.
- LIMIT exige `limitPrice`; MARKET prohíbe ese campo.
- Cotizaciones: antigüedad máxima 300 s y adelanto máximo 30 s. Se ignoran cotizaciones con tiempo igual o anterior al último precio del símbolo. Tiempos UTC normalizados a microsegundos.
- `Idempotency-Key`: 1–128 letras/números/guion/guion bajo. No enviar `userId` en el cuerpo.
- 400 validación; 401 token inválido o sin `user_id`; 403 scope insuficiente; 404 orden inexistente/ajena; 409 saldo/posición insuficiente, conflicto de clave/evento o estado; 503 dependencia/almacenamiento/cotización no disponible.
- Errores de negocio/validación usan Problem Details con `code`; no exponen SQL ni secretos.

## Identidad y configuración

Se siguen las reglas de [User Service](../user-service/docs/identity-contract.md). No se implementan registro/login ni se asignan roles nuevos, responsabilidades del equipo.

| Variable | Integración | Local |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | No usar local/test | `local` |
| `SERVER_PORT` | Opcional | 8083 |
| `SERVER_ADDRESS` | Según despliegue | 127.0.0.1 |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Base exclusiva de Order Service | H2 en memoria, `sa`, sin contraseña |
| `JWT_JWK_SET_URI` | Obligatoria: RS256/JWKS | No se necesita |
| `JWT_ISSUER`, `JWT_AUDIENCES` | Obligatorias, acordarlas con Auth | `stockmarket-local`, `stockmarket` |
| `IDENTITY_USER_ID_CLAIM` | Nombre acordado; propuesta `user_id` | `user_id` |
| `JWT_SECRET` | No habilita HS256 fuera de local/test | Mismo secreto **ficticio** del User Service local |
| `QUOTE_MAX_AGE_SECONDS` | Opcional; por defecto 300 | 300 |

La firma, `iss`, `aud`, expiración y formato de `user_id` se validan. Tokens de servicio sin `user_id` pueden usar rutas internas con scope, pero no operar como un usuario. El gateway del equipo debe **no exponer `/internal/**`**. `.env.example` documenta valores; no se carga automáticamente con `spring-boot:run`.

## Arquitectura y pruebas

`OrderController → OrderEngine → TradingGateway / JDBC`. Un puerto de integración separa órdenes de las implementaciones simuladas. [Decisión arquitectónica](docs/architecture.md).

```bash
./mvnw verify
```

Pruebas de API, motor y JWT: condiciones BUY/SELL, precio favorable/igual/no favorable, MARKET, reservas, liberación, sobregiro/sobreventa, propiedad, payload inválido, replay, eventos fuera de orden, rollback ante fallo después de escribir y concurrencia. H2 permite ejecutarlas sin Docker. No equivalen a pruebas de integración con los servicios externos reales.

## Pendiente para la entrega grupal

- Recuperar el Order Service intermedio si existe fuera de este repo y adaptar esta contribución en vez de mantener dos implementaciones.
- Confirmar con el equipo los contratos REST/eventos, `iss`/`aud`/JWKS/scopes y la regla `user_id`.
- Conectar Market, el Wallet del estudiante 4, Portfolio del 5 y Analytics/Notification del 6 mediante los contratos acordados.
- Implementar la coordinación distribuida antes de habilitar adaptadores remotos; no colocar HTTP dentro de la transacción local asumiendo que puede deshacerse con rollback.
- Añadir el consumidor/relay real de outbox y la prueba de extremo a extremo del equipo. No se usa dinero, cotizaciones ni servicios financieros reales.
