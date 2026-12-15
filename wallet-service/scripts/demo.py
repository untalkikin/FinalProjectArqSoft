"""Demostración del PDF para el estudiante 4, contra un Wallet que ya esté corriendo en el perfil local.

    python scripts/demo.py                          # http://localhost:8085
    python scripts/demo.py http://localhost:8085 | Tee-Object demo-evidencia.txt   (PowerShell)

Recorre: reservar fondos → cancelar y comprobar que el disponible se restaura → ejecutar otra orden y verificar el
movimiento → solicitud repetida → saldo insuficiente → casos sin permiso → feed de eventos.
Cada ejecución usa orderId nuevos, así que se puede correr cuantas veces se quiera.
"""

import json
import sys
import uuid

import httpx

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8085"
ANA = "11111111-1111-4111-8111-111111111111"
c = httpx.Client(base_url=BASE, timeout=5)


def token(query: str) -> dict:
    t = c.post(f"/dev/tokens{query}").json()["access_token"]
    return {"Authorization": f"Bearer {t}"}


def titulo(texto: str) -> None:
    print(f"\n== {texto}")


def mostrar(r: httpx.Response, solo=None) -> dict:
    cuerpo = r.json()
    if solo:
        cuerpo = {k: cuerpo[k] for k in solo if k in cuerpo}
    extra = "  (Idempotent-Replayed)" if r.headers.get("Idempotent-Replayed") else ""
    print(f"{json.dumps(cuerpo, ensure_ascii=False)}  -> HTTP {r.status_code}{extra}")
    return r.json()


def orden(order_id: str, status: str, **extra) -> httpx.Response:
    body = {"orderId": order_id, "userId": ANA, "side": "BUY", "symbol": "AAPL", "quantity": 10,
            "estimatedAmount": 1050.00, "status": status, **extra}
    return c.post("/internal/v1/wallet/order-updates", headers=ORDER, json=body)


ana = token("?sub=local-ana")
bruno = token("?sub=local-bruno")
ORDER = token("?sub=order-service&scope=wallet:write")
eventos = token("?sub=analytics-service&scope=wallet:events:read")
cuenta = ("available", "reserved", "total")

titulo("1. Saldo de Ana: disponible y reservado")
inicial = mostrar(c.get("/api/v1/wallet/me", headers=ana), cuenta)

titulo("2. Order registra una orden limitada de compra: 10 AAPL a máximo $105.00 (reserva $1,050.00)")
a, b = f"demo-{uuid.uuid4().hex[:8]}-A", f"demo-{uuid.uuid4().hex[:8]}-B"
mostrar(orden(a, "PENDING"), ["action", "reservation"])
mostrar(c.get("/api/v1/wallet/me", headers=ana), cuenta)

titulo("3. La orden se cancela -> la reserva se libera y el disponible se restaura")
mostrar(orden(a, "CANCELLED"), ["action"])
despues = mostrar(c.get("/api/v1/wallet/me", headers=ana), cuenta)
print(f"   disponible restaurado: {despues['available'] == inicial['available']}")

titulo("4. Otra orden igual se reserva y se ejecuta a $104.00 -> cobra $1,040.00 y regresan $10.00")
orden(b, "PENDING")
mostrar(orden(b, "EXECUTED", executionPrice=104.00), ["action", "reservation"])
mostrar(c.get("/api/v1/wallet/me", headers=ana), cuenta)

titulo("5. Historial: los movimientos de la orden ejecutada")
for m in c.get("/api/v1/wallet/me/movements?limit=10", headers=ana).json()["movements"]:
    if m["orderId"] in (a, b):
        print(f"   {m['type']:<8} {m['amount']:>10,.2f}  disponible {m['availableAfter']:>12,.2f}  "
              f"reservado {m['reservedAfter']:>10,.2f}  orden {m['orderId']}")

titulo("6. Order repite el aviso de ejecución (reintento o evento duplicado) -> no se cobra dos veces")
mostrar(orden(b, "EXECUTED", executionPrice=104.00), ["action"])
mostrar(c.get("/api/v1/wallet/me", headers=ana), cuenta)

titulo("7. Saldo insuficiente -> 409 y el saldo no cambia")
mostrar(orden(f"demo-{uuid.uuid4().hex[:8]}-C", "PENDING", quantity=1000, estimatedAmount=10_000_000.00),
        ["code", "detail", "available", "required"])

titulo("8. Casos negativos: sin token (401), inversionista en ruta interna (403), cartera ajena (403)")
mostrar(c.get("/api/v1/wallet/me"), ["status", "code", "detail"])
mostrar(c.post(f"/internal/v1/wallet/reservations/{b}/release", headers=ana), ["status", "code", "detail"])
mostrar(c.get(f"/api/v1/wallet/accounts/{ANA}", headers=bruno), ["status", "code", "detail"])

titulo("9. Feed interno de eventos (lo consumen Analytics/Notification)")
feed = c.get("/internal/v1/wallet/events?after=0&limit=500", headers=eventos).json()
for e in [e for e in feed["events"] if e["data"].get("orderId") in (a, b)]:
    print(f"   #{e['sequence']} {e['eventType']:<15} {json.dumps(e['data'], ensure_ascii=False)}")
