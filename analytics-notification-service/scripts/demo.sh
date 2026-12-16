#!/usr/bin/env bash
# Demostración del Estudiante 6: ejecutar operaciones, consultar el resumen y visualizar una notificación.
# Requisitos: servicio arrancado con el perfil 'local' en http://localhost:8086, curl y (opcional) jq.
set -euo pipefail

B=${B:-http://localhost:8086}
ANA=11111111-1111-4111-8111-111111111111
PERIOD="from=2026-11-01T00:00:00Z&to=2027-01-01T00:00:00Z"
pretty() { if command -v jq >/dev/null; then jq "$@"; else cat; fi; }
tok() { curl -sf -X POST "$B/dev/tokens$1" | sed -E 's/.*"access_token":"([^"]+)".*/\1/'; }

USER_TOKEN=$(tok "?sub=local-ana&userId=$ANA")
SERVICE_TOKEN=$(tok "?sub=order-service&scope=events:publish")
RUN=$RANDOM

event() { # $1=eventId $2=orderId $3=symbol $4=side $5=qty $6=price
  cat <<EOF
{"eventId":"$1","eventType":"ORDER_EXECUTED","occurredAt":"$(date -u +%Y-%m-%dT%H:%M:%SZ)",
 "payload":{"orderId":"$2","userId":"$ANA","symbol":"$3","side":"$4","quantity":$5,"executionPrice":$6,"status":"EXECUTED"}}
EOF
}
publish() { curl -s -w '  -> HTTP %{http_code}\n' -X POST "$B/internal/v1/events" \
  -H "Authorization: Bearer $SERVICE_TOKEN" -H 'Content-Type: application/json' -d "$1"; }

echo "== 1. Resumen ANTES (solo CSV histórico del proyecto intermedio) =="
curl -s -H "Authorization: Bearer $USER_TOKEN" "$B/api/v1/analytics/summary?$PERIOD" \
  | pretty '{totals, topSymbols, processing: .processing.mapReduce}'

echo; echo "== 2. Ejecutar dos operaciones (eventos de Order) =="
publish "$(event evt-demo-$RUN-1 ord-demo-$RUN-1 AAPL BUY 10 230.50)"
publish "$(event evt-demo-$RUN-2 ord-demo-$RUN-2 GOOGL SELL 3 175.20)"

echo; echo "== 3. Reenviar el MISMO evento (debe responder 200 DUPLICATE_EVENT y no sumar) =="
publish "$(event evt-demo-$RUN-1 ord-demo-$RUN-1 AAPL BUY 10 230.50)"

echo; echo "== 4. Alerta de precio alcanzada (evento de Market) =="
publish "{\"eventId\":\"evt-demo-$RUN-alert\",\"eventType\":\"PRICE_ALERT_TRIGGERED\",\"occurredAt\":\"$(date -u +%Y-%m-%dT%H:%M:%SZ)\",
  \"payload\":{\"symbol\":\"TSLA\",\"currentPrice\":351.10,\"targetPrice\":350,\"userId\":\"$ANA\"}}"

echo; echo "== 5. Resumen DESPUÉS (CSV + eventos) =="
curl -s -H "Authorization: Bearer $USER_TOKEN" "$B/api/v1/analytics/summary?$PERIOD" \
  | pretty '{totals, topSymbols, processing: .processing.mapReduce}'

echo; echo "== 6. Notificaciones de Ana =="
curl -s -H "Authorization: Bearer $USER_TOKEN" "$B/api/v1/notifications?limit=5" | pretty '{unreadCount, items: [.items[] | {title, message}]}'

echo; echo "== 7. Casos negativos =="
echo -n "Sin token                      "; curl -s -o /dev/null -w '%{http_code}\n' "$B/api/v1/analytics/summary"
echo -n "Usuario publicando un evento   "; curl -s -o /dev/null -w '%{http_code}\n' -X POST "$B/internal/v1/events" \
  -H "Authorization: Bearer $USER_TOKEN" -H 'Content-Type: application/json' -d "$(event x y AAPL BUY 1 1)"
echo -n "Evento inválido                "; curl -s -o /dev/null -w '%{http_code}\n' -X POST "$B/internal/v1/events" \
  -H "Authorization: Bearer $SERVICE_TOKEN" -H 'Content-Type: application/json' -d "$(event bad-$RUN o AAPL HOLD -1 -5)"
