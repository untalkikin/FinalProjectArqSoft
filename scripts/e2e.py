#!/usr/bin/env python3
"""Prueba de extremo a extremo de StockMarket 2.0 contra los 6 servicios reales (docker compose up).

Solo biblioteca estándar. No imprime tokens ni contraseñas. Crea usuarios nuevos con emails aleatorios en cada
ejecución, así que se puede repetir sin limpiar las bases.

    py scripts/e2e.py                    # Windows
    python3 scripts/e2e.py               # Linux / macOS
    py scripts/e2e.py --port-offset 10000   # si publicó los servicios en 18081..18086

Flujo comprobado:
  User      registro (abre la cartera en Wallet), login, roles, 401/403 a datos ajenos
  Market    el administrador pausa el simulador y fija precios controlados
  Order     compra LIMIT → reserva en Wallet → precio alcanzado → ejecución → títulos en Portfolio
            venta LIMIT → reserva de títulos en Portfolio → sobreventa 409 → cancelación libera
            saldo insuficiente 409, orden ajena 404
  Analytics la orden ejecutada y una alerta de precio de Market llegan como notificaciones
"""
import argparse
import json
import sys
import time
import uuid
from decimal import Decimal
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

PORTS = {"user": 8081, "market": 8082, "order": 8083, "portfolio": 8084, "wallet": 8085, "analytics": 8086}


class Api:
    def __init__(self, offset):
        self.base = {name: f"http://127.0.0.1:{port + offset}" for name, port in PORTS.items()}
        self.cid = uuid.uuid4().hex[:12]

    def call(self, service, method, path, body=None, token=None, key=None, expected=None):
        headers = {"Accept": "application/json", "X-Correlation-ID": self.cid}
        if token:
            headers["Authorization"] = "Bearer " + token
        if key:
            headers["Idempotency-Key"] = key
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body).encode()
        req = Request(self.base[service] + path, data=data, headers=headers, method=method)
        try:
            with urlopen(req, timeout=20) as response:
                status, raw = response.status, response.read()
        except HTTPError as error:
            status, raw = error.code, error.read()
        result = json.loads(raw) if raw else None
        if expected is not None and status != expected:
            raise AssertionError(f"{method} {service}{path}: esperado {expected}, recibido {status}: {result}")
        return status, result


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--port-offset", type=int, default=0)
    parser.add_argument("--admin-email", default="admin@stockmarket.test")
    parser.add_argument("--admin-password", default="Admin12345")
    parser.add_argument("--timeout", type=int, default=30, help="segundos de espera para los pasos asíncronos")
    args = parser.parse_args()
    api = Api(args.port_offset)
    checks = []

    def check(condition, label):
        if not condition:
            raise AssertionError("FALLÓ: " + label)
        checks.append(label)
        print("  ✔", label)

    def wait_for(label, probe):
        deadline = time.time() + args.timeout
        while time.time() < deadline:
            value = probe()
            if value:
                return value
            time.sleep(1)
        raise AssertionError(f"FALLÓ (tiempo agotado {args.timeout}s): {label}")

    print(f"Correlation id de esta ejecución: {api.cid}  (búsquelo en 'docker compose logs')")

    # ------------------------------------------------------------------ salud
    print("\n[1] Salud de los 6 servicios")
    for name in PORTS:
        try:
            status, body = api.call(name, "GET", "/actuator/health")
        except URLError as e:
            raise SystemExit(f"{name} no responde en {api.base[name]}: {e}. ¿Ejecutó 'docker compose up -d'?")
        check(status == 200 and body.get("status") == "UP", f"{name} UP")

    # ------------------------------------------------------------------ User + Wallet
    print("\n[2] User Service: registro, login, roles y datos privados")
    suffix = uuid.uuid4().hex[:8]
    users = {}
    for name in ("ana", "bruno"):
        email = f"{name}.{suffix}@stockmarket.test"
        _, account = api.call("user", "POST", "/api/v1/auth/register",
                              {"email": email, "password": "Secreta123", "displayName": name.title()}, expected=201)
        check(account["role"] == "INVERSIONISTA", f"{name}: registro 201 con rol INVERSIONISTA")
        _, login = api.call("user", "POST", "/api/v1/auth/login", {"email": email, "password": "Secreta123"},
                            expected=200)
        users[name] = {"id": login["userId"], "token": login["access_token"]}
    ana, bruno = users["ana"], users["bruno"]
    api.call("user", "POST", "/api/v1/auth/login", {"email": f"ana.{suffix}@stockmarket.test", "password": "mala1234"},
             expected=401)
    check(True, "login con contraseña incorrecta: 401")
    api.call("user", "GET", f"/api/v1/users/{ana['id']}", token=ana["token"], expected=200)
    api.call("user", "GET", f"/api/v1/users/{ana['id']}", token=bruno["token"], expected=403)
    check(True, "Ana lee sus datos (200); Bruno no puede leer los de Ana (403)")
    api.call("user", "GET", "/api/v1/users/me", expected=401)
    check(True, "sin token: 401")
    api.call("user", "GET", "/api/v1/admin/users", token=ana["token"], expected=403)
    check(True, "INVERSIONISTA no entra a /admin: 403")

    _, wallet = api.call("wallet", "GET", "/api/v1/wallet/me", token=ana["token"], expected=200)
    initial = Decimal(str(wallet["available"]))
    check(initial > 0 and Decimal(str(wallet["reserved"])) == 0,
          f"User → Wallet: la cartera de Ana se abrió al registrarse (disponible {initial})")

    _, admin_login = api.call("user", "POST", "/api/v1/auth/login",
                              {"email": args.admin_email, "password": args.admin_password}, expected=200)
    admin = admin_login["access_token"]
    check(admin_login["role"] == "ADMIN", "login del administrador inicial (ADMIN_EMAIL)")

    # ------------------------------------------------------------------ Market
    print("\n[3] Market: precios controlados por el administrador")
    api.call("market", "PUT", "/api/v1/market/admin/simulator", {"running": False}, admin, expected=200)
    api.call("market", "PUT", "/api/v1/market/admin/stocks/AAPL/price", {"price": 100.00}, ana["token"],
             expected=403)
    check(True, "INVERSIONISTA no puede fijar precios: 403")

    def set_price(symbol, price):
        api.call("market", "PUT", f"/api/v1/market/admin/stocks/{symbol}/price", {"price": price}, admin,
                 expected=200)

    try:
        set_price("AAPL", 100.00)
        _, quote = api.call("market", "GET", "/api/v1/market/quotes/AAPL", token=ana["token"], expected=200)
        check(Decimal(str(quote["currentPrice"])) == Decimal("100.00"), "simulador pausado y AAPL = 100.00")
        # Order lee el feed de Market cada 2 s: hay que darle tiempo a ver el 100 antes de crear la orden
        # (si aún tuviera un precio anterior ≤ 90, la compra se ejecutaría de inmediato).
        time.sleep(5)

        # ------------------------------------------------------------------ Order: compra
        print("\n[4] Order: compra LIMIT con reserva en Wallet y ejecución por precio")
        buy = {"side": "BUY", "type": "LIMIT", "symbol": "AAPL", "quantity": 2, "limitPrice": 90}
        key = "e2e-buy-" + suffix

        def create_buy():
            status, body = api.call("order", "POST", "/api/v1/orders", buy, ana["token"], key)
            return body if status == 201 else None  # 400 UNKNOWN_SYMBOL hasta que Order lea el feed de Market

        order = wait_for("Order conoce AAPL por el feed de Market", create_buy)
        check(order["status"] == "PENDING", "compra 2 AAPL a 90 con precio 100: PENDING")
        status, replay = api.call("order", "POST", "/api/v1/orders", buy, ana["token"], key)
        check(status == 200 and replay["id"] == order["id"], "misma Idempotency-Key: 200 y la misma orden")
        _, wallet = api.call("wallet", "GET", "/api/v1/wallet/me", token=ana["token"], expected=200)
        check(Decimal(str(wallet["reserved"])) == Decimal("180.00"), "Order → Wallet: 180.00 reservados")

        set_price("AAPL", 85.00)

        def executed():
            _, body = api.call("order", "GET", f"/api/v1/orders/{order['id']}", token=ana["token"])
            return body if body["status"] == "EXECUTED" else None

        done = wait_for("la orden se ejecuta al bajar el precio", executed)
        check(Decimal(str(done["executionPrice"])) == Decimal("85.00"), "Market → Order: EXECUTED a 85.00")
        _, wallet = api.call("wallet", "GET", "/api/v1/wallet/me", token=ana["token"], expected=200)
        check(Decimal(str(wallet["available"])) == initial - Decimal("170.00")
              and Decimal(str(wallet["reserved"])) == 0, "Wallet cobró 170.00 y liberó el sobrante")
        _, portfolio = api.call("portfolio", "GET", "/api/v1/portfolio/me", token=ana["token"], expected=200)
        aapl = next((p for p in portfolio["positions"] if p["symbol"] == "AAPL"), None)
        check(aapl is not None and aapl["quantity"] == 2, "Order → Portfolio: Ana tiene 2 AAPL")

        # ------------------------------------------------------------------ Order: venta
        print("\n[5] Order: venta con reserva de títulos en Portfolio")
        sell = {"side": "SELL", "type": "LIMIT", "symbol": "AAPL", "quantity": 2, "limitPrice": 120}
        _, pending_sell = api.call("order", "POST", "/api/v1/orders", sell, ana["token"], "e2e-sell-" + suffix,
                                   expected=201)
        check(pending_sell["status"] == "PENDING", "venta 2 AAPL a 120: PENDING (títulos reservados)")
        _, oversell = api.call("order", "POST", "/api/v1/orders", {**sell, "quantity": 1}, ana["token"],
                               "e2e-oversell-" + suffix, expected=409)
        check(oversell["code"] == "INSUFFICIENT_POSITION", "vender 1 más: 409 INSUFFICIENT_POSITION")
        _, cancelled = api.call("order", "POST", f"/api/v1/orders/{pending_sell['id']}/cancel",
                                token=ana["token"], expected=200)
        check(cancelled["status"] == "CANCELLED", "cancelar la venta: CANCELLED")
        _, resold = api.call("order", "POST", "/api/v1/orders", {**sell, "quantity": 1, "limitPrice": 200},
                             ana["token"], "e2e-resell-" + suffix, expected=201)
        check(resold["status"] == "PENDING", "tras cancelar, los títulos vuelven a estar disponibles")
        api.call("order", "POST", f"/api/v1/orders/{resold['id']}/cancel", token=ana["token"], expected=200)

        _, broke = api.call("order", "POST", "/api/v1/orders",
                            {"side": "BUY", "type": "LIMIT", "symbol": "AAPL", "quantity": 100000, "limitPrice": 90},
                            bruno["token"], "e2e-broke-" + suffix, expected=409)
        check(broke["code"] == "INSUFFICIENT_FUNDS", "Bruno sin saldo suficiente: 409 INSUFFICIENT_FUNDS")
        api.call("order", "GET", f"/api/v1/orders/{order['id']}", token=bruno["token"], expected=404)
        check(True, "Bruno no ve la orden de Ana: 404")

        # ------------------------------------------------------------------ Analytics
        print("\n[6] Analytics & Notification: eventos de Order y Market")

        def notification(user, kind):
            def probe():
                _, body = api.call("analytics", "GET", "/api/v1/notifications", token=user["token"])
                return next((n for n in body["items"] if n["type"] == kind), None)
            return probe

        wait_for("notificación de orden ejecutada", notification(ana, "ORDER_EXECUTED"))
        check(True, "Order → Analytics: Ana recibió la notificación ORDER_EXECUTED")

        set_price("MSFT", 300.00)
        api.call("market", "POST", "/api/v1/market/alerts", {"symbol": "MSFT", "targetPrice": 310.00,
                                                             "condition": "ABOVE"}, bruno["token"], expected=201)
        set_price("MSFT", 315.00)
        wait_for("notificación de alerta de precio", notification(bruno, "PRICE_ALERT"))
        check(True, "Market → Analytics: Bruno recibió la alerta MSFT ≥ 310")
        _, summary = api.call("analytics", "GET", "/api/v1/analytics/summary", token=ana["token"], expected=200)
        check(summary is not None and "totals" in summary, "resumen de actividad disponible")
    finally:
        api.call("market", "PUT", "/api/v1/market/admin/simulator", {"running": True}, admin)

    print(f"\nRESULTADO: PASS ({len(checks)} comprobaciones). Simulador de Market reanudado.")


if __name__ == "__main__":
    try:
        main()
    except AssertionError as error:
        print("\n" + str(error), file=sys.stderr)
        sys.exit(1)
