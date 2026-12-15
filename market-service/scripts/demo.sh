#!/usr/bin/env bash
# Demostración del Market Service (perfil local). Requiere el servicio en http://localhost:8082 y curl.
# Uso: ./scripts/demo.sh   (o B=http://otro-host:8082 ./scripts/demo.sh)
set -euo pipefail
B=${B:-http://localhost:8082}
tok() { curl -s -X POST "$B/dev/tokens$1" | sed -E 's/.*"access_token":"([^"]+)".*/\1/'; }
step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
call() { curl -s -w '  -> HTTP %{http_code}\n' "$@"; }

ANA=$(tok '')                                            # inversionista (user_id de Ana)
BRUNO=$(tok '?sub=local-bruno')                          # otro inversionista
ADMIN=$(tok '?sub=local-admin&userId=33333333-3333-4333-8333-333333333333&roles=ADMIN')
SVC=$(tok '?sub=order-service&scope=market:events:read') # token de servicio

step "1. Catálogo"
call -H "Authorization: Bearer $ANA" "$B/api/v1/market/stocks"

step "2. Cambio de precio simulado (dos lecturas separadas por un tick)"
call -H "Authorization: Bearer $ANA" "$B/api/v1/market/quotes/AAPL"
sleep "${WAIT:-6}"
call -H "Authorization: Bearer $ANA" "$B/api/v1/market/quotes/AAPL"

step "3. Pausar el simulador y fijar un precio controlado (AAPL = 100.00)"
call -X PUT -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"running":false}' \
  "$B/api/v1/market/admin/simulator"
call -X PUT -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"price":100.00}' \
  "$B/api/v1/market/admin/stocks/AAPL/price"

step "4. Ana crea una alerta: AAPL >= 105.00"
R=$(curl -s -X POST -H "Authorization: Bearer $ANA" -H 'Content-Type: application/json' \
  -d '{"symbol":"AAPL","targetPrice":105.00}' "$B/api/v1/market/alerts"); echo "$R"
ALERT=$(echo "$R" | sed -E 's/.*"alertId":"([^"]+)".*/\1/')

step "5. Precio 104.99 -> la alerta sigue ACTIVE (alertsTriggered = 0)"
call -X PUT -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"price":104.99}' \
  "$B/api/v1/market/admin/stocks/AAPL/price"

step "6. Precio 105.40 -> la alerta se dispara (alertsTriggered = 1)"
call -X PUT -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"price":105.40}' \
  "$B/api/v1/market/admin/stocks/AAPL/price"
call -H "Authorization: Bearer $ANA" "$B/api/v1/market/alerts/$ALERT"

step "7. Evento PRICE_ALERT_TRIGGERED en el feed interno (lo consume Notification)"
call -H "Authorization: Bearer $SVC" "$B/internal/v1/market/events?type=PRICE_ALERT_TRIGGERED&limit=5"

step "8. Casos negativos: sin token (401), inversionista en admin (403), alerta ajena (404), feed sin scope (403)"
call "$B/api/v1/market/quotes/AAPL"
call -X POST -H "Authorization: Bearer $ANA" "$B/api/v1/market/admin/simulator/tick"
call -H "Authorization: Bearer $BRUNO" "$B/api/v1/market/alerts/$ALERT"
call -H "Authorization: Bearer $ANA" "$B/internal/v1/market/events"

step "9. Reanudar el simulador"
call -X PUT -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"running":true}' \
  "$B/api/v1/market/admin/simulator"
