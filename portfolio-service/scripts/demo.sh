#!/usr/bin/env bash
# Demostración del Portfolio Service (perfil local). Requiere curl y bash (Git Bash en Windows).
#
#   ./scripts/demo.sh          Demo completa. Portfolio en :8083 y, si está arrancado, Market Service en :8082: la demo
#                              pausa su simulador y fija precios controlados para que las cifras coincidan con el README.
#                              Sin Market Service, arranque Portfolio con MARKET_CLIENT_MODE=mock (mismos precios).
#   ./scripts/demo.sh caida    Fallo controlado. Detenga antes el Market Service (Portfolio en modo http).
#
# Variables opcionales: P=http://host:8083  M=http://host:8082
set -euo pipefail
P=${P:-http://localhost:8083}
M=${M:-http://localhost:8082}
ADMIN_ID=33333333-3333-4333-8333-333333333333
ANA_ID=11111111-1111-4111-8111-111111111111

tok() { curl -s -X POST "$1/dev/tokens$2" | sed -E 's/.*"access_token":"([^"]+)".*/\1/'; }
step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }
pretty() { if command -v jq >/dev/null 2>&1; then jq .; else cat; echo; fi; }
call() {
  local out code
  out=$(curl -s -w '\n%{http_code}' "$@")
  code=${out##*$'\n'}
  out=${out%$'\n'*}
  if [ -n "$out" ]; then printf '%s\n' "$out" | pretty; fi
  echo "  -> HTTP $code"
}
newuuid() {
  printf '%04x%04x-%04x-4%03x-%04x-%04x%04x%04x\n' $RANDOM $RANDOM $RANDOM $((RANDOM % 4096)) \
    $((RANDOM % 16384 + 32768)) $RANDOM $RANDOM $RANDOM
}
json() { printf '{"orderId":"%s","userId":"%s","side":"%s","symbol":"%s","quantity":%s,"executionPrice":%s}' "$@"; }
execute() { call -X POST -H "Authorization: Bearer $ORDER" -H 'Content-Type: application/json' -d "$(json "$@")" \
  "$P/internal/v1/portfolio/executions"; }

ANA=$(tok "$P" '')                                                 # inversionista (user_id de Ana)
BRUNO=$(tok "$P" '?sub=local-bruno')                               # otro inversionista
ADMIN=$(tok "$P" "?sub=local-admin&userId=$ADMIN_ID&roles=ADMIN")
ORDER=$(tok "$P" '?sub=order-service&scope=portfolio:write')       # token de servicio de Order

if [ "${1:-}" = "caida" ]; then
  step "Fallo controlado: Market Service detenido → 503 MARKET_UNAVAILABLE (sin portafolio parcial)"
  call -H "Authorization: Bearer $ANA" "$P/api/v1/portfolio/me"
  step "El registro de ejecuciones no depende del Market Service: sigue funcionando"
  U=$(newuuid)
  execute "ord-$U-1" "$U" BUY AAPL 1 190.00
  exit 0
fi

MARKET=no
if curl -s -o /dev/null -f "$M/actuator/health"; then MARKET=yes; fi

if [ "$MARKET" = yes ]; then
  MADMIN=$(tok "$M" "?sub=local-admin&userId=$ADMIN_ID&roles=ADMIN")
  setprice() { call -X PUT -H "Authorization: Bearer $MADMIN" -H 'Content-Type: application/json' \
    -d "{\"price\":$2}" "$M/api/v1/market/admin/stocks/$1/price" >/dev/null; echo "   $1 = $2"; }
  step "0. Market Service disponible: pausar el simulador y fijar precios controlados"
  call -X PUT -H "Authorization: Bearer $MADMIN" -H 'Content-Type: application/json' -d '{"running":false}' \
    "$M/api/v1/market/admin/simulator"
  setprice AAPL 190.00; setprice MSFT 410.00; setprice TSLA 220.00; setprice GOOGL 165.00; setprice AMZN 180.00
else
  step "0. Market Service no disponible en $M"
  note "Si Portfolio corre con MARKET_CLIENT_MODE=mock, usa los mismos precios: AAPL 190, MSFT 410, TSLA 220."
fi

step "1. Portafolio de Ana: valor de adquisición vs valor actual, ordenado por valor de posición"
call -H "Authorization: Bearer $ANA" "$P/api/v1/portfolio/me"

step "2. Cómo se calcula el rendimiento (AAPL y totales)"
note "costBasis     = quantity × averagePrice  = 10 × 180.00 = 1800.00   (lo que costó)"
note "marketValue   = quantity × currentPrice  = 10 × 190.00 = 1900.00   (lo que vale hoy)"
note "unrealizedPnL = marketValue − costBasis  = 1900.00 − 1800.00 = 100.00"
note "returnPercent = unrealizedPnL / costBasis × 100 = 100 / 1800 × 100 = 5.56 %"
note "weightPercent = marketValue / Σ marketValue × 100 = 1900 / 3820 × 100 = 49.74 %"
note "Totales: costo 3850.00, valor 3820.00, P&L −30.00 → −30 / 3850 × 100 = −0.78 %"
note "(No es el promedio de 5.56, −12.00 y 2.50 = −1.31 %: se pondera por el dinero invertido.)"

if [ "$MARKET" = yes ]; then
  step "3. Cambia el precio en el Market Service (AAPL 190 → 200) y el portafolio se recalcula"
  setprice AAPL 200.00
  note "Esperado: AAPL 2000.00 (+200.00, 11.11 %), total 3920.00 (+70.00, 1.82 %)"
  call -H "Authorization: Bearer $ANA" "$P/api/v1/portfolio/me"
fi

step "4. Contrato Order → Portfolio con un usuario nuevo"
U=$(newuuid)
USER=$(tok "$P" "?sub=demo-user&userId=$U")
note "userId = $U"
note "4a. Compra 10 AAPL @ 180.00 → 201, posición 10 @ 180.0000"
execute "ord-$U-1" "$U" BUY AAPL 10 180.00
note "4b. Compra 10 AAPL @ 200.00 → promedio (10×180 + 10×200) / 20 = 190.0000"
execute "ord-$U-2" "$U" BUY AAPL 10 200.00
note "4c. Order reenvía la misma ejecución (evento duplicado) → 200, applied=false, la cantidad sigue en 20"
execute "ord-$U-2" "$U" BUY AAPL 10 200.00
note "4d. Venta de 5 @ 210.00 → quedan 15, el promedio no cambia (190.0000)"
execute "ord-$U-3" "$U" SELL AAPL 5 210.00
note "4e. Venta de 100 (más de lo que tiene) → 409 INSUFFICIENT_POSITION, sin cambios"
execute "ord-$U-4" "$U" SELL AAPL 100 210.00
note "4f. Portafolio del usuario nuevo"
call -H "Authorization: Bearer $USER" "$P/api/v1/portfolio/me"

step "5. Casos negativos (usuario sin permiso)"
note "Sin token → 401"
call "$P/api/v1/portfolio/me"
note "Bruno pide el portafolio de Ana → 403"
call -H "Authorization: Bearer $BRUNO" "$P/api/v1/portfolio/users/$ANA_ID"
note "Ana intenta registrar una ejecución (ruta interna de Order) → 403"
call -X POST -H "Authorization: Bearer $ANA" -H 'Content-Type: application/json' \
  -d "$(json "ord-x" "$ANA_ID" BUY AAPL 1000 1.00)" "$P/internal/v1/portfolio/executions"
note "Un ADMIN sí puede consultar el portafolio de Ana (mejora secundaria) → 200"
call -H "Authorization: Bearer $ADMIN" "$P/api/v1/portfolio/users/$ANA_ID"

if [ "$MARKET" = yes ]; then
  step "6. Restaurar AAPL y reanudar el simulador del Market Service"
  setprice AAPL 190.00
  call -X PUT -H "Authorization: Bearer $MADMIN" -H 'Content-Type: application/json' -d '{"running":true}' \
    "$M/api/v1/market/admin/simulator"
fi
