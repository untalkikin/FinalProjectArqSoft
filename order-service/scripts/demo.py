#!/usr/bin/env python3
"""Repeatable HTTP acceptance demo. Standard library only. Never prints tokens.
Run against a LOCAL synthetic instance: python3 scripts/demo.py
"""
import argparse
import json
import uuid
from datetime import datetime, timezone
from decimal import Decimal
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8083")
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    if not base.startswith(("http://127.0.0.1:", "http://localhost:")):
        parser.error("La demo solo se ejecuta contra localhost y datos sintéticos.")

    def request(method, path, body=None, token=None, key=None, expected=200):
        headers = {"Accept": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        if key:
            headers["Idempotency-Key"] = key
        if body is not None:
            headers["Content-Type"] = "application/json"
        req = Request(base + path, data=None if body is None else json.dumps(body).encode(), headers=headers, method=method)
        try:
            with urlopen(req, timeout=15) as response:
                status, raw = response.status, response.read()
        except HTTPError as error:
            status, raw = error.code, error.read()
        result = json.loads(raw)
        if status != expected:
            raise RuntimeError(f"{method} {path}: esperado {expected}, recibido {status}: {result}")
        return result

    token = request("POST", "/dev/tokens")["access_token"]
    service = request("POST", "/dev/tokens?scope=market:publish%20orders:events:read")["access_token"]
    symbol = "DEMO" + uuid.uuid4().hex[:6].upper()
    evidence = {"simulated": True, "symbol": symbol, "checks": []}

    def check(condition, label):
        if not condition:
            raise RuntimeError("FALLÓ: " + label)
        evidence["checks"].append(label)

    def quote(price):
        return {"eventId": str(uuid.uuid4()), "symbol": symbol, "currentPrice": price,
                "timestamp": datetime.now(timezone.utc).isoformat(timespec="microseconds")}

    before = request("GET", "/dev/wallet", token=token)
    request("POST", "/internal/v1/quotes", quote(100), service)
    body = {"type": "LIMIT", "side": "BUY", "symbol": symbol, "quantity": 2, "limitPrice": 90}
    key = str(uuid.uuid4())
    order = request("POST", "/api/v1/orders", body, token, key, 201)
    check(order["status"] == "PENDING", "Cotización 100 y límite de compra 90: PENDING")
    replay = request("POST", "/api/v1/orders", body, token, key)
    check(replay["id"] == order["id"], "Solicitud repetida devuelve la misma orden")
    reserved = request("GET", "/dev/wallet", token=token)
    check(Decimal(str(reserved["reserved"])) == Decimal(str(before["reserved"])) + 180, "Reserva simulada de 180 sin compra definitiva")
    event = quote(85)
    result = request("POST", "/internal/v1/quotes", event, service)
    check(result["executed"] == 1, "Cotización 85 ejecuta la orden una sola vez")
    duplicate = request("POST", "/internal/v1/quotes", event, service)
    check(duplicate["duplicate"] and duplicate["executed"] == 0, "Evento duplicado ignorado")
    final = request("GET", "/api/v1/orders/" + order["id"], token=token)
    check(final["status"] == "EXECUTED" and final["executionPrice"] == 85, "EXECUTED al precio observado de 85")
    wallet = request("GET", "/dev/wallet", token=token)
    check(Decimal(str(wallet["available"])) == Decimal(str(before["available"])) - 170, "Cargo de 170 y liberación del excedente de reserva")
    positions = request("GET", "/dev/portfolio", token=token)
    check(any(p["symbol"] == symbol and p["quantity"] == 2 for p in positions), "Portfolio simulado recibe dos acciones")

    body["limitPrice"] = 80
    pending = request("POST", "/api/v1/orders", body, token, str(uuid.uuid4()), 201)
    cancelled = request("POST", "/api/v1/orders/" + pending["id"] + "/cancel", token=token)
    check(cancelled["status"] == "CANCELLED", "Segunda orden pendiente cancelada")
    request("POST", "/api/v1/orders/" + pending["id"] + "/cancel", token=token)
    released = request("GET", "/dev/wallet", token=token)
    check(released == wallet, "Cancelación repetida libera la reserva exactamente una vez")
    request("GET", "/api/v1/orders", expected=401)
    check(True, "Consulta sin JWT rechazada con 401")
    request("POST", "/internal/v1/quotes", quote(75), token, expected=403)
    check(True, "Usuario sin scope no puede publicar cotizaciones: 403")
    other = request("POST", "/dev/tokens?userId=22222222-2222-4222-8222-222222222222")["access_token"]
    request("GET", "/api/v1/orders/" + order["id"], token=other, expected=404)
    check(True, "Otro usuario no puede consultar la orden")
    evidence["orderId"] = order["id"]
    evidence["cancelledOrderId"] = pending["id"]
    evidence["walletBefore"] = before
    evidence["walletAfter"] = released
    evidence["result"] = "PASS"
    print(json.dumps(evidence, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
