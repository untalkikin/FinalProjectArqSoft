# User Service — StockMarket 2.0

Microservicio responsable de los **usuarios de StockMarket 2.0**: registro, inicio de sesión con **JWT**, **roles**
(`ADMIN` e `INVERSIONISTA`), perfiles y vinculación entre la identidad del emisor de tokens y el `userId` interno.
Versión `0.2.0`.

**Estudiante 1 · Seguridad básica de usuarios** → ver [Qué cubre del enunciado](#estudiante-1--qué-cubre-del-enunciado)
y la [demostración con Yaak](#demostración-con-yaak-estudiante-1).

## Responsabilidad y dependencias

**Hace**

- **Registro** (`POST /api/v1/auth/register`) e **inicio de sesión** (`POST /api/v1/auth/login`) con email y
  contraseña (hash BCrypt).
- **Emite** el JWT de acceso con `user_id` y `roles`, con el formato que ya validan Market, Order, Wallet y Analytics.
- **Roles** `ADMIN` e `INVERSIONISTA`; un ADMIN lista usuarios y cambia roles (`/api/v1/admin/**`).
- **Protege los datos privados**: `GET /api/v1/users/{userId}` solo para el propio usuario o un ADMIN (403 a otro).
- Guarda el perfil de cada usuario (`userId`, `displayName`, `createdAt`, `updatedAt`) en su propia base PostgreSQL.
- Mantiene la vinculación única `(iss, sub) -> userId` y **genera** el `userId` (UUID) en el alta.
- Expone el perfil propio (`GET /api/v1/users/me`, ruta pública) y el alta idempotente
  (`PUT /internal/v1/users/by-identity`, ruta interna).
- Valida los JWT con Spring Security OAuth2 Resource Server: firma, expiración, emisor, audiencia, scope, roles y claim `user_id`.

**No hace:** suspensión de cuentas, recuperación de contraseña, *refresh tokens*, revocación de tokens ni edición de
perfil. Están fuera del alcance del enunciado.

| Módulo | Relación | Estado |
|---|---|---|
| Market, Order, Wallet, Analytics | Validan el JWT del login: mismo `iss`, `aud`, secreto HS256 en local y claims `user_id` / `roles` | Compatible en el perfil `local` sin cambios en esos servicios |
| Auth externo (opcional) | Si el equipo usa otro emisor, publica su JWKS (`JWT_JWK_SET_URI`) y llama al alta interna | Soportado; entonces el login local responde 503 |
| API Gateway | Expone `/api/**` y **no** debe exponer `/internal/**` | Pendiente |
| Portfolio, Orders y otros | Leen `user_id` del JWT como clave del usuario | Propuesta |

## Requisitos

- Java 21 (JDK).
- Docker con Docker Compose v2. Se usa para PostgreSQL local **y** para las pruebas con Testcontainers.
- No hace falta instalar Maven: se incluye el wrapper (`./mvnw` en bash, `.\mvnw.cmd` en Windows).

## Configuración

### Variables de entorno

| Variable | Obligatoria fuera de `local` | Valor en perfil `local` | Descripción |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | — | `local` | `local` activa los valores ficticios, HS256, `/dev/tokens` y los datos de prueba |
| `SERVER_PORT` | No | `8081` | Puerto HTTP |
| `DB_URL` | **Sí** | `jdbc:postgresql://localhost:5433/user_service` | JDBC de PostgreSQL |
| `DB_USERNAME` | **Sí** | `user_service` | Usuario de la BD |
| `DB_PASSWORD` | **Sí** | `local-dev-password` | Contraseña de la BD |
| `JWT_SIGNING_KEY_PATH` | Una de las dos | — | PEM PKCS#8 con la clave privada RSA. El User Service **emite** los tokens del login (RS256) y publica `/.well-known/jwks.json` |
| `JWT_JWK_SET_URI` | Una de las dos | — | URL del JWKS de un emisor **externo** (RS256). Entonces el login responde 503 |
| `JWT_ISSUER` | **Sí** | `stockmarket-local` | Valor exacto esperado en `iss` (y el que pone el login) |
| `JWT_AUDIENCES` | **Sí** | `stockmarket` | Audiencias aceptadas, separadas por comas. `aud` debe contener alguna |
| `JWT_SECRET` | No se acepta | `local-dev-secret-change-me-0123456789abcdef` | Secreto HS256 (≥ 32 bytes). **Solo perfil `local`**; es el mismo de Market, Order, Wallet y Analytics |
| `JWT_ACCESS_TOKEN_TTL` | No | `PT1H` | Vigencia del token del login (ISO-8601, máximo 24 h) |
| `ROLES_CLAIM` | No | `roles` | Claim con los roles (igual que Market y Wallet) |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | No | — | Crea el primer ADMIN al arrancar si el email no existe. En `local` ya existe `admin@stockmarket.local` |
| `PROVISIONING_SCOPE` | No | `users:provision` | Scope requerido en la ruta interna |
| `IDENTITY_SUBJECT_IS_USER_ID` | No | `false` | `true` si se acuerda que `sub` es el UUID interno |
| `IDENTITY_USER_ID_CLAIM` | No | `user_id` | Nombre del claim con el UUID interno |

Fuera de `local` el servicio **no arranca** sin `JWT_ISSUER`, `JWT_AUDIENCES` y una de `JWT_SIGNING_KEY_PATH` o
`JWT_JWK_SET_URI` (no ambas). Tampoco arranca si solo se le da `JWT_SECRET`. Ejemplo con valores ficticios en
[`.env.example`](.env.example).

Ejemplo de integración en el que el User Service es el emisor (valores ficticios):

```bash
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-signing.pem   # fuera de git
export DB_URL=jdbc:postgresql://user-db:5432/user_service DB_USERNAME=user_service DB_PASSWORD='***'
export JWT_SIGNING_KEY_PATH=/run/secrets/jwt-signing.pem
export JWT_ISSUER=http://user-service:8081 JWT_AUDIENCES=stockmarket
export ADMIN_EMAIL=admin@example.invalid ADMIN_PASSWORD='***'
java -jar target/user-service-0.2.0-SNAPSHOT.jar
# Los demás servicios: JWT_JWK_SET_URI=http://user-service:8081/.well-known/jwks.json y el mismo JWT_ISSUER
```

### PostgreSQL con Docker Compose

`docker-compose.yml` levanta PostgreSQL 16 con credenciales ficticias en el puerto **5433** del host. Los datos
persisten en el volumen `user-db-data`.

```bash
docker compose up -d --wait user-db   # solo la base, esperando a que esté sana
docker compose ps                     # estado
docker compose stop             # parar SIN borrar datos
```

> `docker compose down -v` **borra** el volumen y todos los perfiles locales. Úselo solo si quiere empezar de cero.

### Migraciones (Flyway)

| Migración | Contenido |
|---|---|
| `V1__create_user_profiles.sql` | Tabla `user_profiles` y trigger de `updated_at` |
| `V2__create_user_identities.sql` | Tabla `user_identities`: PK `(issuer, subject)`, `UNIQUE (user_id, issuer)`, FK diferida al perfil |
| `V3__create_user_credentials.sql` | Tabla `user_credentials`: email único, hash BCrypt y rol (`ADMIN`/`INVERSIONISTA`), FK diferida al perfil |

- Todos los perfiles usan **el mismo conjunto** de migraciones (`classpath:db/migration`) con validación estricta.
- Los **datos de prueba** no son migraciones. Los inserta `LocalSeedData` al arrancar, solo con el perfil `local`, con
  `ON CONFLICT DO NOTHING`. Se puede ejecutar cualquier número de veces sin duplicar nada y no modifica perfiles editados.
  Usuarios de prueba:

| userId | `iss` / `sub` | displayName |
|---|---|---|
| `11111111-1111-4111-8111-111111111111` | `stockmarket-local` / `local-ana` | `[PRUEBA] Ana Inversionista` |
| `22222222-2222-4222-8222-222222222222` | `stockmarket-local` / `local-bruno` | `[PRUEBA] Bruno Trader` |

#### Transición de bases creadas con la versión 0.1.0

**Por qué hacía falta `ignore-migration-patterns`:** en 0.1.0 los datos de prueba eran la migración repetible
`R__local_test_users.sql`, que solo el perfil `local` añadía a las `locations`. Esa migración queda registrada en
`flyway_schema_history`. Al arrancar sin `local` (o ahora, que el script ya no existe), Flyway encuentra una migración
aplicada que no puede resolver y falla la validación.

**Cómo se resuelve ahora:**

- `LegacyLocalSeedFlywayCustomizer` relaja la validación **solo** si encuentra exactamente esa fila heredada, y lo
  avisa en el log. Las bases nuevas se validan de forma estricta.
- No se borra historial ni datos.
- V2 se aplica de forma normal y, en el siguiente arranque con `local`, se crean las vinculaciones de los perfiles de prueba existentes.

**Completar la transición** (una vez por base, cuando el equipo lo decida):

```bash
./mvnw flyway:repair -Dflyway.url=jdbc:postgresql://localhost:5433/user_service \
  -Dflyway.user=user_service -Dflyway.password=local-dev-password
./mvnw flyway:validate -Dflyway.url=jdbc:postgresql://localhost:5433/user_service \
  -Dflyway.user=user_service -Dflyway.password=local-dev-password      # debe terminar en BUILD SUCCESS
```

`repair` añade una fila `DELETE` que marca la migración retirada como borrada. Conserva las filas anteriores y no toca
datos. Después, el aviso desaparece del log. Cuando todas las bases del equipo lo hayan ejecutado, se puede eliminar
`LegacyLocalSeedFlywayCustomizer`. Este procedimiento está verificado en un PostgreSQL desechable y en
`FlywayTransitionTest`.

## Ejecución desde un checkout limpio

Todos los comandos se ejecutan dentro de `user-service/`.

```bash
cd user-service
docker compose up -d --wait user-db                           # 1. Solo PostgreSQL en localhost:5433
./mvnw spring-boot:run -Dspring-boot.run.profiles=local      # 2. Servicio en http://localhost:8081
#   Windows:  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
curl http://localhost:8081/actuator/health                    # 3. {"status":"UP"...}
```

JAR: `./mvnw package` y luego `java -jar target/user-service-0.2.0-SNAPSHOT.jar --spring.profiles.active=local`.

## Pruebas

```bash
./mvnw test          # requiere Docker en ejecución
```

Las de integración usan PostgreSQL 16 real (Testcontainers 1.21.4, compatible con Docker Engine 29) y,
en modo integración, un emisor de prueba que firma RS256 y publica su JWKS por HTTP, como el emisor real. Sin Docker,
las pruebas de integración **fallan**: no se omiten. Surefire fija un `DB_URL` inválido para que ninguna prueba pueda
escribir en la base de desarrollo. Sin Docker se pueden ejecutar las unitarias de seguridad (16):

```bash
./mvnw test -Dtest='SecurityConfigTest,TokenServiceTest,RoleAndScopeAuthoritiesConverterTest'
#   Windows: .\mvnw.cmd test "-Dtest=SecurityConfigTest,TokenServiceTest,RoleAndScopeAuthoritiesConverterTest"
```

| Clase | Qué cubre |
|---|---|
| `AuthApiTest` (12) — **Estudiante 1** | Registro → login → recurso protegido; email duplicado sin distinguir mayúsculas (409); validaciones (400) sin escrituras; contraseña incorrecta y email desconocido con el mismo 401; **401** sin token, con token falsificado, expirado o con el rol alterado; **403** de un inversionista a los datos de otro y a `/admin`; ADMIN lista, consulta y cambia roles; no puede quitarse su propio rol; admin inicial idempotente; JWKS sin parte privada |
| `TokenServiceTest` (8, sin Docker) | HS256 local validado con el mismo decodificador que el resto de servicios; RS256 con la clave propia; firma de otra clave, rol alterado y token expirado rechazados; 503 sin emisor; clave débil o inválida |
| `RoleAndScopeAuthoritiesConverterTest` (4, sin Docker) | `roles` (lista o texto) → `ROLE_*`, `scope` → `SCOPE_*` |
| `UserProfileApiTest` (15) | JWT válido, `aud` incorrecta, otra `aud` aceptada, `iss` incorrecto, expirado, clave no publicada, HS256 en modo JWKS, sin token, `user_id` que coincide, que no coincide o que no es UUID, identidad sin perfil (404), mismo `sub` con otro `iss`, V1 a V3 aplicadas |
| `ProvisioningApiTest` (15) | Sin token (401), usuario final (403), otros scopes (403), 201 y luego 200 con el mismo UUID, reintento que conserva el `displayName` editado, alta seguida de `GET /me` con y sin `user_id`, validaciones (400), **16 altas HTTP simultáneas ×5 repeticiones: un 201, mismo UUID, un solo perfil** |
| `SubjectIsUserIdModeTest` (4) | Modo `sub = userId`: `userId == sub`, `sub` que no es UUID, perfil heredado sin vinculación, altas concurrentes |
| `LocalProfileTest` (5) | Perfil `local`: datos de prueba, idempotencia (sin rastro en Flyway), `/dev/tokens`, alta local y el guion de la demostración con los usuarios semilla |
| `FlywayTransitionTest` (5) | Validación estricta en bases nuevas, base 0.1.0 (falla en modo estricto y migra con el ajuste), `repair`, arranque alternando con y sin `local` sobre la misma base |
| `OpenApiContractTest` (2) | `openapi.yaml` se puede parsear, sus `$ref` resuelven y documenta exactamente las rutas implementadas |
| `SecurityConfigTest` (4, sin Docker) | HS256 rechazado fuera de `local`, `iss` y `aud` obligatorios, secreto corto |

## Endpoints

| Método | Ruta | Tipo | Autenticación | Respuestas |
|---|---|---|---|---|
| `POST` | `/api/v1/auth/register` | **Pública** | Ninguna. Crea una cuenta `INVERSIONISTA` | 201 · 400 · 409 |
| `POST` | `/api/v1/auth/login` | **Pública** | Ninguna. Devuelve el JWT | 200 · 400 · 401 · 503 |
| `GET` | `/.well-known/jwks.json` | **Pública** (servicios) | Ninguna. Clave pública RS256 (vacía en local) | 200 |
| `GET` | `/api/v1/users/me` | **Pública** (cliente) | JWT de usuario | 200 · 401 · 404 |
| `GET` | `/api/v1/users/{userId}` | **Pública** | JWT: el propio usuario o `ADMIN` | 200 · 400 · 401 · 403 · 404 |
| `GET` | `/api/v1/admin/users?limit&offset` | Administración | JWT con rol `ADMIN` | 200 · 400 · 401 · 403 |
| `PUT` | `/api/v1/admin/users/{userId}/role` | Administración | JWT con rol `ADMIN` | 200 · 400 · 401 · 403 · 404 · 409 |
| `PUT` | `/internal/v1/users/by-identity` | **Interna** (servicio de alta) | JWT de servicio con scope `users:provision` | 201 · 200 · 400 · 401 · 403 · 409 |
| `GET` | `/actuator/health` | Operación | Ninguna | 200 |
| `POST` | `/dev/tokens` | **Solo perfil `local`**, fuera del contrato | Ninguna | 200. En otros perfiles responde 404 |

Contrato completo: [`docs/openapi.yaml`](docs/openapi.yaml). Contrato de identidad: [`docs/identity-contract.md`](docs/identity-contract.md).

### Esquemas

**`UserProfile`** (200 de `GET /api/v1/users/me`):

```json
{ "userId": "uuid", "displayName": "string (1-100)", "createdAt": "date-time", "updatedAt": "date-time" }
```

**`ProvisionUserRequest`** (cuerpo de `PUT /internal/v1/users/by-identity`):

```json
{ "issuer": "string = JWT_ISSUER", "subject": "string (≤255)", "displayName": "string (1-100)" }
```

**`ProvisionedUser`** (201 o 200):

```json
{ "userId": "uuid", "issuer": "string", "subject": "string", "displayName": "string (valor actual)",
  "createdAt": "date-time", "updatedAt": "date-time" }
```

**`Problem`** (todos los errores, `application/problem+json`, RFC 9457 más `code`). En el caso 400 incluye además `errors`:

```json
{ "type": "https://stockmarket.example/problems/validation-error", "title": "Bad Request", "status": 400,
  "detail": "La solicitud no es válida", "instance": "/internal/v1/users/by-identity",
  "code": "VALIDATION_ERROR", "errors": [ { "field": "issuer", "message": "..." } ] }
```

| `code` | HTTP | Cuándo |
|---|---|---|
| `UNAUTHENTICATED` | 401 | Sin token o token inválido (firma, `exp`, `iss`, `aud`, `user_id` que no es UUID) |
| `IDENTITY_MISMATCH` | 401 | `user_id` no coincide con la vinculación `(iss, sub)` |
| `FORBIDDEN` | 403 | Falta el scope de aprovisionamiento |
| `USER_PROFILE_NOT_FOUND` | 404 | Identidad válida sin perfil |
| `VALIDATION_ERROR` | 400 | Cuerpo inválido o `issuer` no admitido |
| `BAD_REQUEST`, `NOT_FOUND`, … | 4xx | Errores HTTP genéricos (JSON mal formado, ruta inexistente) |
| `IDENTITY_CONFLICT` | 409 | Conflicto con otra vinculación del mismo usuario y emisor |
| `INTERNAL_ERROR` | 500 | Error inesperado |

### Ejemplos curl (perfil `local`)

`POST /dev/tokens` simula al emisor. Parámetros: `sub` (por defecto `local-ana`), `userId` (añade el claim `user_id`),
`scope` y `aud`. Con bash:

```bash
B=http://localhost:8081
tok() { curl -s -X POST "$B/dev/tokens$1" | sed -E 's/.*"access_token":"([^"]+)".*/\1/'; }

# Perfil de prueba -> 200
curl -H "Authorization: Bearer $(tok '')" $B/api/v1/users/me

# Sin token -> 401 UNAUTHENTICATED
curl -i $B/api/v1/users/me

# Audiencia incorrecta -> 401 UNAUTHENTICATED
curl -i -H "Authorization: Bearer $(tok '?aud=portfolio-api')" $B/api/v1/users/me

# Identidad válida sin perfil -> 404 USER_PROFILE_NOT_FOUND
curl -i -H "Authorization: Bearer $(tok '?sub=local-nadie')" $B/api/v1/users/me

# Usuario final en la ruta interna -> 403 FORBIDDEN
curl -i -X PUT -H "Authorization: Bearer $(tok '')" -H "Content-Type: application/json" \
  -d '{"issuer":"stockmarket-local","subject":"local-diana","displayName":"Diana Demo"}' \
  $B/internal/v1/users/by-identity
```

PowerShell:

```powershell
$TOKEN = (Invoke-RestMethod -Method Post "http://localhost:8081/dev/tokens?sub=local-ana").access_token
Invoke-RestMethod -Headers @{ Authorization = "Bearer $TOKEN" } http://localhost:8081/api/v1/users/me
```

## Diagrama de secuencia: alta, reintento, JWT y `GET /users/me`

```mermaid
sequenceDiagram
    autonumber
    actor U as Usuario
    participant A as Auth / registro (emisor)
    participant S as User Service
    participant DB as PostgreSQL
    participant M as Otro módulo

    U->>A: Se registra
    A->>A: Crea la cuenta (iss, sub)
    A->>S: PUT /internal/v1/users/by-identity<br/>Bearer (token de servicio, scope users:provision)<br/>{issuer, subject, displayName}
    S->>S: Valida JWT (JWKS, exp, iss, aud) y scope
    S->>DB: BEGIN · INSERT user_identities ... ON CONFLICT (issuer, subject) DO NOTHING
    DB-->>S: 1 fila (identidad nueva)
    S->>DB: INSERT user_profiles · COMMIT
    S-->>A: 201 {userId}
    Note over A,S: Reintento (timeout, reenvío o alta simultánea)
    A->>S: PUT /internal/v1/users/by-identity (mismo issuer y subject)
    S->>DB: INSERT ... ON CONFLICT DO NOTHING → 0 filas · SELECT user_id
    S-->>A: 200 {mismo userId, displayName actual}
    A->>A: Guarda userId y lo configura como claim user_id
    U->>A: Inicia sesión
    A-->>U: JWT {iss, sub, aud, exp, user_id}
    U->>S: GET /api/v1/users/me (Bearer JWT)
    S->>S: Valida firma, exp, iss y aud
    alt token inválido
        S-->>U: 401 UNAUTHENTICATED
    else token válido
        S->>DB: SELECT user_id FROM user_identities WHERE issuer=iss AND subject=sub
        alt sin vinculación
            S-->>U: 404 USER_PROFILE_NOT_FOUND
        else user_id del token ≠ vinculación
            S-->>U: 401 IDENTITY_MISMATCH
        else coincide (o el token no trae user_id)
            S->>DB: SELECT * FROM user_profiles WHERE user_id = ?
            S-->>U: 200 UserProfile
        end
    end
    U->>M: Petición con el mismo JWT
    M->>M: Valida el JWT y usa el claim user_id como userId
```

## Contrato para los otros módulos (resumen)

| Elemento | Valor / regla | Estado |
|---|---|---|
| `iss` | `JWT_ISSUER` (coincidencia exacta) | Valor de integración **pendiente** |
| `aud` | Debe contener una de `JWT_AUDIENCES` | Propuesta: `stockmarket`. **Pendiente** |
| JWKS | `JWT_JWK_SET_URI`, firma RS256 | URL **pendiente** |
| Regla para obtener `userId` | Leer el claim **`user_id`** (UUID). El User Service resuelve `(iss, sub)` con su tabla y comprueba que `user_id` coincide | Claim **propuesto**, lo configura Auth |
| Permiso de la ruta interna | Scope `users:provision` en `scope`/`scp` de un token de servicio | Nombre y mecanismo de emisión **pendientes** |
| Quién genera `userId` | El User Service, en el alta interna | Implementado |
| Quién da de alta | Auth/registro, vía `PUT /internal/v1/users/by-identity` (idempotente) | Propuesta |
| Errores | RFC 9457 con `code` | Propuesta de convención común |

Detalle completo en [`docs/identity-contract.md`](docs/identity-contract.md).

## Guía de validación conjunta

### A. En local (verificable hoy, sin el emisor real)

Con el servicio arrancado con `local`:

```bash
B=http://localhost:8081
tok() { curl -s -X POST "$B/dev/tokens$1" | sed -E 's/.*"access_token":"([^"]+)".*/\1/'; }
SVC=$(tok '?sub=registration-service&scope=users:provision')     # token de servicio simulado
SUBJ=local-demo-$RANDOM                                           # identidad nueva en cada ejecución
BODY="{\"issuer\":\"stockmarket-local\",\"subject\":\"$SUBJ\",\"displayName\":\"Usuario Demo\"}"

# 1. Alta -> 201 y userId
curl -s -w ' -> %{http_code}\n' -X PUT -H "Authorization: Bearer $SVC" -H "Content-Type: application/json" \
  -d "$BODY" $B/internal/v1/users/by-identity

# 2. Repetir el alta -> 200 y el MISMO userId
R=$(curl -s -X PUT -H "Authorization: Bearer $SVC" -H "Content-Type: application/json" -d "$BODY" \
  $B/internal/v1/users/by-identity); echo "$R"
USER_ID=$(echo "$R" | sed -E 's/.*"userId":"([^"]+)".*/\1/')

# 3. El "emisor" incluye user_id en el token del usuario; consultar el perfil -> 200 con ese userId
TOKEN=$(tok "?sub=$SUBJ&userId=$USER_ID")
curl -s -H "Authorization: Bearer $TOKEN" $B/api/v1/users/me; echo

# 4. Lo que ve otro módulo: el payload del JWT contiene el mismo user_id
echo "$TOKEN" | cut -d. -f2 | tr '_-' '/+' | { read p; while [ $((${#p} % 4)) -ne 0 ]; do p="$p="; done; echo "$p" | base64 -d; echo; }
```

Resultado obtenido: el alta devolvió 201 con `userId 3eaa63f1-…`, el reintento devolvió 200 con el mismo `userId`,
`/users/me` devolvió 200 con ese `userId` y el payload contenía `"user_id":"3eaa63f1-…"`.

### B. Con el emisor real y el Compose compartido (la ejecuta el equipo)

1. **Auth** publica su JWKS y comunica `iss`, `aud`, el scope de servicio y cómo se obtiene el token de servicio.
2. Arrancar el User Service **sin** perfil `local`, con `JWT_JWK_SET_URI`, `JWT_ISSUER`, `JWT_AUDIENCES` y `DB_*`
   del Compose compartido. Comprobar en el log que Flyway aplicó V1 y V2.
3. **Auth** registra un usuario de prueba y llama al alta con su token de servicio: debe recibir 201 y un `userId`.
4. **Auth** repite la misma llamada: debe recibir 200 y el mismo `userId`.
5. Con un token de **usuario final**, llamar a la ruta interna: debe recibir 403.
6. El usuario inicia sesión. Su JWT debe traer `user_id` = el `userId` del paso 3.
7. `GET /api/v1/users/me` con ese JWT: debe devolver 200 con ese `userId`.
8. **Otro módulo** (por ejemplo, Portfolio) recibe el mismo JWT, lo valida con el mismo JWKS, `iss` y `aud`, y
   registra o lee datos con `user_id`. Debe coincidir con el `userId` de los pasos 3, 4 y 7.
9. Verificar que el gateway **no** expone `/internal/**`.

## Estudiante 1 · Qué cubre del enunciado

| Requisito | Implementación |
|---|---|
| Registro e inicio de sesión | `POST /api/v1/auth/register` (email único, contraseña con BCrypt) y `POST /api/v1/auth/login` |
| Generar y validar un token JWT | `TokenService` firma (HS256 en local / RS256 con `JWT_SIGNING_KEY_PATH`); `SecurityConfig` valida firma, `exp`, `iss`, `aud` y `user_id` |
| Distinguir ADMIN e INVERSIONISTA | Claim `roles` → `ROLE_ADMIN` / `ROLE_INVERSIONISTA`. El registro crea `INVERSIONISTA`; `/api/v1/admin/**` exige `ADMIN` |
| Un usuario no accede a los datos privados de otro | `GET /api/v1/users/{userId}`: 403 si no es el propio ni ADMIN (sin revelar si el ID existe) |
| Demostración: login, recurso protegido, 401/403 | [Demostración con Yaak](#demostración-con-yaak-estudiante-1) |
| Pruebas de autenticación y autorización | `AuthApiTest`, `TokenServiceTest`, `RoleAndScopeAuthoritiesConverterTest`, `LocalProfileTest` |
| Mejora secundaria (solo una) | Administración de roles: `GET /api/v1/admin/users` y `PUT /api/v1/admin/users/{userId}/role` |

**Escenario obligatorio "Usuario sin permiso"** (§5): un `INVERSIONISTA` recibe 403 al pedir los datos de otro usuario
o una ruta de administración. Sin token, o con un token alterado o expirado, recibe 401.

### Decisión arquitectónica

**El User Service es el emisor de tokens y los demás servicios solo validan.** Cada servicio sigue siendo un
*resource server* sin estado: no consulta al User Service en cada petición, solo comprueba la firma y los claims.

- **Mismo formato que ya consume el equipo.** El token lleva `iss`, `aud`, `sub`, `user_id` y `roles`, igual que los
  `/dev/tokens` con los que Market, Order, Wallet y Analytics ya se probaron. En el perfil `local` se firma con el
  mismo secreto HS256, así que **el token del login funciona en los cinco servicios sin modificarlos**.
- **Fuera de local, RS256 con JWKS.** La clave privada solo la tiene el User Service. Los demás reciben la clave
  pública en `/.well-known/jwks.json`, la misma variable `JWT_JWK_SET_URI` que ya exigen. Ningún servicio puede
  falsificar tokens.
- **Roles en el token, no en cada servicio.** El rol se decide al iniciar sesión, a partir de la base de datos, y
  viaja firmado. Un cambio de rol se aplica en el siguiente login; los tokens vigentes duran como máximo 1 h.
- **Contraseñas:** BCrypt con sal por contraseña. El login responde igual, y con el mismo coste, si el email no existe
  o si la contraseña es incorrecta, para no revelar qué cuentas existen.
- **Consistencia:** registro en una transacción; la unicidad del email en PostgreSQL decide entre registros
  simultáneos y las FK diferidas evitan perfiles huérfanos (mismo patrón que el alta interna).

```mermaid
sequenceDiagram
    autonumber
    actor U as Usuario (Yaak)
    participant US as User Service :8081
    participant DB as PostgreSQL
    participant M as Market / Order / Wallet / Analytics
    U->>US: POST /api/v1/auth/register {email, password, displayName}
    US->>DB: credenciales (BCrypt) + vinculación (iss, sub) + perfil · COMMIT
    US-->>U: 201 {userId, role: INVERSIONISTA}
    U->>US: POST /api/v1/auth/login
    US->>DB: hash y rol del email
    US-->>U: 200 {access_token (JWT: user_id, roles), expires_in}
    U->>US: GET /api/v1/users/{otroUserId} (Bearer)
    US-->>U: 403 FORBIDDEN
    U->>M: GET ... (mismo Bearer)
    M->>M: valida firma, iss, aud, exp y lee user_id / roles
    M-->>U: 200 (o 403 si la ruta exige ADMIN)
```

## Demostración con Yaak (Estudiante 1)

[Yaak](https://yaak.app) es un cliente de API de escritorio, como Postman.

**1. Arrancar el servicio** (requiere Docker Desktop abierto):

```powershell
cd user-service
docker compose up -d --wait user-db                                # solo la base de datos (puerto 5433)
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"     # http://localhost:8081 (deje la terminal abierta)
```

Alternativa todo en Docker, sin JDK: `docker compose up -d --build` levanta la base **y** el servicio (no ejecute
además `mvnw`, porque ambos usan el puerto 8081). Logs: `docker compose logs -f user-service`.

Usuarios de prueba del perfil `local` (contraseñas **ficticias**):

| Email | Contraseña | Rol | userId |
|---|---|---|---|
| `ana@stockmarket.local` | `Ana12345` | INVERSIONISTA | `11111111-1111-4111-8111-111111111111` |
| `bruno@stockmarket.local` | `Bruno12345` | INVERSIONISTA | `22222222-2222-4222-8222-222222222222` |
| `admin@stockmarket.local` | `Admin12345` | ADMIN | `33333333-3333-4333-8333-333333333333` |

**2. Importar la colección.** En Yaak: menú del workspace → **Import** → elegir
[`postman/user-service-auth.postman_collection.json`](postman/user-service-auth.postman_collection.json).
Yaak convierte la colección de Postman: 14 peticiones numeradas en el orden de la demo y las variables `base_url`,
`token_ana`, `token_admin`, `ana_id`, `bruno_id` y `nuevo_id`. Si alguna variable no aparece, créela en
**Environments**.

**3. Guion.** Después de cada login, copie `access_token` de la respuesta en la variable correspondiente
(`token_ana` o `token_admin`). En lugar de copiar, puede encadenarlo con la función de plantilla **Response** de
Yaak (*Response → Body*, JSONPath `$.access_token`).

| # | Petición de la colección | Resultado esperado | Qué demuestra |
|---|---|---|---|
| 01 | Registro (Carla) | **201**, `role: INVERSIONISTA` | Registro. Copie `userId` en `nuevo_id` |
| 02 | Registro repetido | **409** `EMAIL_ALREADY_REGISTERED` | Email único (sin distinguir mayúsculas) |
| 03 | Login con contraseña incorrecta | **401** `INVALID_CREDENTIALS` | No se emite token |
| 04 | Login Ana | **200** con `access_token` → `token_ana` | Generación del JWT (pegarlo en [jwt.io](https://jwt.io): `user_id`, `roles`, `exp`) |
| 05 | Perfil **sin** token | **401** `UNAUTHENTICATED` | Endpoint protegido |
| 06 | Perfil propio con `token_ana` | **200** perfil de Ana | Validación del JWT |
| 07 | Datos propios de Ana | **200** con email y rol | El dueño accede a sus datos |
| 08 | Ana pide los datos de Bruno | **403** `FORBIDDEN` | **Un usuario no ve los datos privados de otro** |
| 09 | Ana en `/api/v1/admin/users` | **403** `FORBIDDEN` | INVERSIONISTA no es ADMIN |
| 10 | Login admin | **200** → `token_admin` (`roles: ["ADMIN"]`) | Segundo rol |
| 11 | Admin lista usuarios | **200** | ADMIN accede a la administración |
| 12 | Admin cambia el rol de Carla a ADMIN | **200** `role: ADMIN` | Mejora secundaria |
| 13 | Admin consulta a Bruno | **200** | ADMIN puede ver a cualquier usuario |
| 14 | JWKS público | **200** `{"keys": []}` en local | El secreto HS256 nunca se publica |

Extra para la defensa: cambie una letra del token en el paso 06 y obtendrá **401**, porque la firma ya no coincide.
Con Market levantado (`:8082`), `token_ana` también sirve en `GET http://localhost:8082/api/v1/market/stocks`.

Para la evidencia del entregable, capture los pasos 04, 05, 06, 08, 09 y 11.

## Estructura

```
user-service/
├── docker-compose.yml, .env.example
├── docs/openapi.yaml                 Contrato HTTP (público + interno)
├── docs/identity-contract.md         Contrato de identidad para los otros módulos
├── postman/                          Colección importable en Yaak o Postman (demo del Estudiante 1)
└── src/main/java/com/stockmarket/userservice/
    ├── auth/           Registro, login, roles, datos privados y administración (Estudiante 1)
    ├── profile/        GET /api/v1/users/me
    ├── provisioning/   PUT /internal/v1/users/by-identity
    ├── identity/       Vinculación (iss, sub) -> userId y resolución desde el JWT
    ├── security/       Emisión (TokenService, JWKS) y validación de JWT: firma, iss, aud, roles, scope, user_id
    ├── error/          Problem Details
    ├── flyway/         Ajuste temporal para bases 0.1.0
    └── dev/            Solo perfil local: /dev/tokens y datos de prueba
```

## Supuestos y decisiones pendientes

**Supuestos tomados**

1. No hay acuerdo de que `sub` sea nuestro UUID. Por eso `sub` se trata como externo y se vincula `(iss, sub)`.
   El modo `sub = userId` está disponible con `IDENTITY_SUBJECT_IS_USER_ID=true`.
2. El alta inicial es por HTTP. No se usan eventos porque no hay ningún contrato acordado.
3. Los tokens de servicio vienen del mismo emisor y con la misma audiencia que los de usuario.
4. Una identidad sin perfil recibe 404. El perfil no se crea automáticamente en `GET /users/me`.

**Pendiente con Auth**

- [ ] URL del JWKS, valor de `iss` y audiencias de integración.
- [ ] Mecanismo y nombre del scope para el token de servicio (por ejemplo, *client credentials* con `users:provision`).
- [ ] Que el emisor añada el claim `user_id` con el `userId` devuelto por el alta, y el nombre definitivo del claim.
- [ ] Confirmar si `sub` es externo (comportamiento por defecto) o nuestro UUID (`IDENTITY_SUBJECT_IS_USER_ID=true`).

**Pendiente con los otros módulos y la infraestructura**

- [ ] Que todos los módulos usen `user_id` como clave del usuario y validen los tokens con el mismo `iss` y `aud`.
- [ ] Si algún módulo necesita perfiles ajenos (propuesta: `GET /internal/v1/users/{userId}` con su propio scope).
- [ ] El gateway no debe exponer `/internal/**`.
- [ ] Compose compartido: nombre del servicio de BD, puertos y credenciales.
- [ ] Convención de errores común (aquí: RFC 9457 con `code`) y el dominio real de `type`.
- [ ] Edición de perfil (propuesta: `PATCH /api/v1/users/me`, solo `displayName`), suspensión de cuentas y
      recuperación de contraseña: fuera del alcance del Estudiante 1.
- [ ] Ejecutar `flyway:repair` en las bases creadas con 0.1.0 y después retirar `LegacyLocalSeedFlywayCustomizer`.
