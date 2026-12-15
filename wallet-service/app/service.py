"""Reglas de negocio del Wallet: saldo disponible, saldo reservado y movimientos.

La idea central es que el dinero de un usuario vive en dos bolsas:

- ``available``: lo que puede usar para una orden nueva.
- ``reserved``: lo apartado para órdenes limitadas de compra que siguen PENDING.

Cada orden de compra tiene a lo más una reserva, identificada por su ``orderId``. La reserva nace ACTIVE y termina
de una sola forma: RELEASED (la orden se canceló o se rechazó y el dinero regresa a ``available``) o SETTLED (la orden
se ejecutó, se cobra el importe real y el sobrante, si lo hay, regresa a ``available``).

Todas las operaciones son idempotentes: repetir una solicitud con el mismo ``orderId`` devuelve el resultado
original sin registrar otro movimiento. Eso cubre los reintentos de Order por timeout y los eventos duplicados.
"""

from __future__ import annotations

import json
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from decimal import ROUND_HALF_UP, Decimal

from app.db import Database
from app.errors import WalletError

CENT = Decimal("0.01")


def now() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def to_cents(amount: Decimal | float | str) -> int:
    return int((Decimal(str(amount)).quantize(CENT, rounding=ROUND_HALF_UP) * 100).to_integral_value())


def money(cents: int | None) -> float | None:
    return None if cents is None else round(cents / 100, 2)


@dataclass
class Result:
    status: int
    body: dict
    replayed: bool = False


class WalletService:
    def __init__(self, db: Database):
        self.db = db

    # ---------------------------------------------------------------- vistas

    @staticmethod
    def account_view(acc: dict) -> dict:
        return {
            "userId": acc["user_id"],
            "available": money(acc["available_cents"]),
            "reserved": money(acc["reserved_cents"]),
            "total": money(acc["available_cents"] + acc["reserved_cents"]),
            "currency": "USD",
            "updatedAt": acc["updated_at"],
        }

    @staticmethod
    def reservation_view(r: dict) -> dict:
        return {
            "orderId": r["order_id"],
            "userId": r["user_id"],
            "symbol": r["symbol"],
            "quantity": r["quantity"],
            "reservedAmount": money(r["amount_cents"]),
            "status": r["status"],
            "executionPrice": money(r["execution_price_cents"]),
            "settledAmount": money(r["settled_cents"]),
            "createdAt": r["created_at"],
            "updatedAt": r["updated_at"],
        }

    @staticmethod
    def movement_view(m: dict) -> dict:
        return {
            "movementId": m["movement_id"],
            "orderId": m["order_id"],
            "type": m["type"],
            "amount": money(m["amount_cents"]),
            "availableAfter": money(m["available_after_cents"]),
            "reservedAfter": money(m["reserved_after_cents"]),
            "correlationId": m["correlation_id"],
            "createdAt": m["created_at"],
        }

    # ---------------------------------------------------------------- consultas

    def get_account(self, user_id: str) -> dict:
        acc = self.db.one("SELECT * FROM accounts WHERE user_id=?", user_id)
        if not acc:
            raise WalletError(404, "WALLET_NOT_FOUND", "El usuario no tiene cartera")
        return acc

    def list_movements(self, user_id: str, limit: int = 100) -> list[dict]:
        self.get_account(user_id)
        filas = self.db.all("SELECT * FROM movements WHERE user_id=? ORDER BY created_at DESC, rowid DESC LIMIT ?",
                            user_id, limit)
        return [self.movement_view(m) for m in filas]

    def get_reservation(self, order_id: str) -> dict:
        r = self.db.one("SELECT * FROM reservations WHERE order_id=?", order_id)
        if not r:
            raise WalletError(404, "RESERVATION_NOT_FOUND", "No existe una reserva para esa orden")
        return r

    def list_reservations(self, user_id: str, status: str | None = None) -> list[dict]:
        sql, args = "SELECT * FROM reservations WHERE user_id=?", [user_id]
        if status:
            sql += " AND status=?"
            args.append(status)
        return [self.reservation_view(r) for r in self.db.all(sql + " ORDER BY created_at DESC", *args)]

    def events(self, after: int, limit: int, event_type: str | None) -> dict:
        sql, args = "SELECT * FROM wallet_events WHERE sequence > ?", [after]
        if event_type:
            sql += " AND event_type = ?"
            args.append(event_type)
        filas = self.db.all(sql + " ORDER BY sequence LIMIT ?", *args, limit)
        eventos = [{"sequence": f["sequence"], "eventId": f["event_id"], "eventType": f["event_type"],
                    "occurredAt": f["occurred_at"], "data": json.loads(f["data"])} for f in filas]
        return {"events": eventos, "nextAfter": eventos[-1]["sequence"] if eventos else after}

    # ---------------------------------------------------------------- piezas internas (dentro de una transacción)

    def _account_for_update(self, user_id: str) -> dict:
        return self.get_account(user_id)

    def _save_account(self, acc: dict, available: int, reserved: int, ts: str) -> dict:
        # Las restricciones CHECK de la tabla son la última línea de defensa: un saldo negativo nunca se guarda.
        self.db.execute("UPDATE accounts SET available_cents=?, reserved_cents=?, updated_at=? WHERE user_id=?",
                        available, reserved, ts, acc["user_id"])
        return {**acc, "available_cents": available, "reserved_cents": reserved, "updated_at": ts}

    def _movement(self, key: str, acc: dict, order_id: str | None, kind: str, cents: int, cid: str | None, ts: str):
        self.db.execute(
            "INSERT INTO movements (movement_id, idempotency_key, user_id, order_id, type, amount_cents, "
            "available_after_cents, reserved_after_cents, correlation_id, created_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
            str(uuid.uuid4()), key, acc["user_id"], order_id, kind, cents,
            acc["available_cents"], acc["reserved_cents"], cid, ts)

    def _event(self, event_type: str, data: dict, ts: str):
        self.db.execute("INSERT INTO wallet_events (event_id, event_type, occurred_at, data) VALUES (?,?,?,?)",
                        str(uuid.uuid4()), event_type, ts, json.dumps({**data, "timestamp": ts}))

    # ---------------------------------------------------------------- operaciones

    def open_account(self, user_id: str, initial_cents: int, cid: str | None = None) -> Result:
        """Abre la cartera con el saldo inicial. Repetirla no cambia nada (200 con la cartera actual)."""
        with self.db.transaction():
            ya = self.db.one("SELECT * FROM accounts WHERE user_id=?", user_id)
            if ya:
                return Result(200, self.account_view(ya), replayed=True)
            ts = now()
            self.db.execute("INSERT INTO accounts VALUES (?,?,?,?,?)", user_id, initial_cents, 0, ts, ts)
            acc = self.get_account(user_id)
            if initial_cents > 0:
                self._movement(f"DEPOSIT:opening:{user_id}", acc, None, "DEPOSIT", initial_cents, cid, ts)
            self._event("WALLET_OPENED", {"userId": user_id, "available": money(initial_cents)}, ts)
        return Result(201, self.account_view(acc))

    def reserve(self, order_id: str, user_id: str, symbol: str, quantity: int, amount_cents: int,
                cid: str | None = None) -> Result:
        """Aparta el importe estimado de una orden limitada de compra."""
        with self.db.transaction():
            previa = self.db.one("SELECT * FROM reservations WHERE order_id=?", order_id)
            if previa:
                misma = (previa["user_id"], previa["symbol"], previa["quantity"], previa["amount_cents"]) == \
                        (user_id, symbol, quantity, amount_cents)
                if not misma:
                    raise WalletError(409, "IDEMPOTENCY_CONFLICT",
                                      "Ya existe una reserva para esa orden con otros datos")
                return Result(200, self._with_account(previa), replayed=True)

            if self.db.one("SELECT 1 FROM movements WHERE idempotency_key=?", f"DEBIT:{order_id}"):
                raise WalletError(409, "ORDER_ALREADY_EXECUTED",
                                  "Esa orden ya se cobró como orden de mercado; no se puede reservar")

            acc = self._account_for_update(user_id)
            if acc["available_cents"] < amount_cents:
                raise WalletError(409, "INSUFFICIENT_FUNDS",
                                  f"Saldo disponible de ${money(acc['available_cents']):,.2f}; "
                                  f"la orden requiere ${money(amount_cents):,.2f}",
                                  available=money(acc["available_cents"]), required=money(amount_cents))

            ts = now()
            acc = self._save_account(acc, acc["available_cents"] - amount_cents,
                                     acc["reserved_cents"] + amount_cents, ts)
            self.db.execute("INSERT INTO reservations (order_id, user_id, symbol, quantity, amount_cents, status, "
                            "created_at, updated_at) VALUES (?,?,?,?,?, 'ACTIVE', ?, ?)",
                            order_id, user_id, symbol, quantity, amount_cents, ts, ts)
            self._movement(f"RESERVE:{order_id}", acc, order_id, "RESERVE", amount_cents, cid, ts)
            self._event("FUNDS_RESERVED", {"orderId": order_id, "userId": user_id, "symbol": symbol,
                                           "quantity": quantity, "amount": money(amount_cents)}, ts)
            reserva = self.get_reservation(order_id)
        return Result(201, self._with_account(reserva, acc))

    def release(self, order_id: str, cid: str | None = None) -> Result:
        """Libera la reserva de una orden cancelada o rechazada: el dinero vuelve a estar disponible."""
        with self.db.transaction():
            r = self.get_reservation(order_id)
            if r["status"] == "RELEASED":
                return Result(200, self._with_account(r), replayed=True)
            if r["status"] == "SETTLED":
                raise WalletError(409, "RESERVATION_NOT_ACTIVE",
                                  "La orden ya se ejecutó; su reserva no se puede liberar")

            ts = now()
            acc = self._account_for_update(r["user_id"])
            acc = self._save_account(acc, acc["available_cents"] + r["amount_cents"],
                                     acc["reserved_cents"] - r["amount_cents"], ts)
            self.db.execute("UPDATE reservations SET status='RELEASED', updated_at=? WHERE order_id=?", ts, order_id)
            self._movement(f"RELEASE:{order_id}", acc, order_id, "RELEASE", r["amount_cents"], cid, ts)
            self._event("FUNDS_RELEASED", {"orderId": order_id, "userId": r["user_id"],
                                           "amount": money(r["amount_cents"])}, ts)
            r = self.get_reservation(order_id)
        return Result(200, self._with_account(r, acc))

    def settle(self, order_id: str, execution_price_cents: int, quantity: int | None = None,
               cid: str | None = None) -> Result:
        """Cobra una orden limitada ejecutada.

        Se reservó ``cantidad × precio límite``, pero una compra limitada puede ejecutarse a un precio menor. Se cobra
        ``cantidad × precio de ejecución`` desde lo reservado y el sobrante regresa a ``available``.
        """
        with self.db.transaction():
            r = self.get_reservation(order_id)
            if quantity is not None and quantity != r["quantity"]:
                raise WalletError(400, "QUANTITY_MISMATCH",
                                  f"La reserva es por {r['quantity']} títulos y se intentó liquidar {quantity}")
            if r["status"] == "SETTLED":
                if r["execution_price_cents"] != execution_price_cents:
                    raise WalletError(409, "IDEMPOTENCY_CONFLICT",
                                      "La orden ya se liquidó con otro precio de ejecución")
                return Result(200, self._with_account(r), replayed=True)
            if r["status"] == "RELEASED":
                raise WalletError(409, "RESERVATION_NOT_ACTIVE",
                                  "La orden se canceló y su reserva ya se liberó; no se puede cobrar")

            cobro = r["quantity"] * execution_price_cents
            if cobro > r["amount_cents"]:
                raise WalletError(409, "SETTLEMENT_EXCEEDS_RESERVATION",
                                  f"El importe ejecutado (${money(cobro):,.2f}) supera lo reservado "
                                  f"(${money(r['amount_cents']):,.2f})")
            sobrante = r["amount_cents"] - cobro

            ts = now()
            acc = self._account_for_update(r["user_id"])
            acc = self._save_account(acc, acc["available_cents"] + sobrante,
                                     acc["reserved_cents"] - r["amount_cents"], ts)
            self.db.execute("UPDATE reservations SET status='SETTLED', execution_price_cents=?, settled_cents=?, "
                            "updated_at=? WHERE order_id=?", execution_price_cents, cobro, ts, order_id)
            # El historial muestra los dos pasos por separado: el cargo real y el sobrante que regresa.
            self._movement(f"DEBIT:{order_id}", {**acc, "available_cents": acc["available_cents"] - sobrante,
                                                  "reserved_cents": acc["reserved_cents"] + sobrante},
                           order_id, "DEBIT", cobro, cid, ts)
            if sobrante:
                self._movement(f"RELEASE:{order_id}", acc, order_id, "RELEASE", sobrante, cid, ts)
            self._event("FUNDS_SETTLED", {"orderId": order_id, "userId": r["user_id"], "symbol": r["symbol"],
                                          "quantity": r["quantity"], "executionPrice": money(execution_price_cents),
                                          "amount": money(cobro), "released": money(sobrante)}, ts)
            r = self.get_reservation(order_id)
        return Result(200, self._with_account(r, acc))

    def debit(self, order_id: str, user_id: str, amount_cents: int, cid: str | None = None) -> Result:
        """Cargo directo, para órdenes de mercado (las que ya existían en el proyecto intermedio)."""
        return self._direct("DEBIT", order_id, user_id, amount_cents, cid)

    def credit(self, order_id: str, user_id: str, amount_cents: int, cid: str | None = None) -> Result:
        """Abono por una venta ejecutada."""
        return self._direct("CREDIT", order_id, user_id, amount_cents, cid)

    def _direct(self, kind: str, order_id: str, user_id: str, cents: int, cid: str | None) -> Result:
        key = f"{kind}:{order_id}"
        with self.db.transaction():
            previo = self.db.one("SELECT * FROM movements WHERE idempotency_key=?", key)
            if previo:
                if (previo["user_id"], previo["amount_cents"]) != (user_id, cents):
                    raise WalletError(409, "IDEMPOTENCY_CONFLICT", "Esa orden ya tiene un movimiento con otros datos")
                acc = self.get_account(user_id)
                return Result(200, {"movement": self.movement_view(previo), "account": self.account_view(acc)},
                              replayed=True)
            if kind == "DEBIT" and self.db.one("SELECT 1 FROM reservations WHERE order_id=?", order_id):
                raise WalletError(409, "RESERVATION_EXISTS",
                                  "La orden tiene una reserva: debe liquidarse con /settle, no con un cargo directo")

            acc = self._account_for_update(user_id)
            if kind == "DEBIT" and acc["available_cents"] < cents:
                raise WalletError(409, "INSUFFICIENT_FUNDS",
                                  f"Saldo disponible de ${money(acc['available_cents']):,.2f}; "
                                  f"se requieren ${money(cents):,.2f}",
                                  available=money(acc["available_cents"]), required=money(cents))
            ts = now()
            delta = -cents if kind == "DEBIT" else cents
            acc = self._save_account(acc, acc["available_cents"] + delta, acc["reserved_cents"], ts)
            self._movement(key, acc, order_id, kind, cents, cid, ts)
            self._event("FUNDS_DEBITED" if kind == "DEBIT" else "FUNDS_CREDITED",
                        {"orderId": order_id, "userId": user_id, "amount": money(cents)}, ts)
            mov = self.db.one("SELECT * FROM movements WHERE idempotency_key=?", key)
        return Result(201, {"movement": self.movement_view(mov), "account": self.account_view(acc)})

    def _with_account(self, reserva: dict, acc: dict | None = None) -> dict:
        acc = acc or self.get_account(reserva["user_id"])
        return {"reservation": self.reservation_view(reserva), "account": self.account_view(acc)}

    # ---------------------------------------------------------------- adaptador del contrato Order → Wallet

    def apply_order_update(self, order: dict, cid: str | None = None) -> Result:
        """Recibe la orden tal como la define el contrato del PDF y decide qué hacer según su estado.

        Así Order solo tiene que avisar "mi orden cambió" con los mismos campos siempre. El mismo método puede
        atender mañana un evento del bus en lugar de una llamada REST, sin cambiar las reglas.
        """
        order_id, user_id = order["orderId"], order["userId"]
        side, status = order["side"], order["status"]
        reserva = self.db.one("SELECT * FROM reservations WHERE order_id=?", order_id)

        if side == "BUY" and status == "PENDING":
            if order.get("estimatedAmount") is None:
                raise WalletError(400, "VALIDATION_ERROR", "Una compra PENDING requiere estimatedAmount")
            return self._tag("RESERVE", self.reserve(order_id, user_id, order["symbol"], order["quantity"],
                                                     to_cents(order["estimatedAmount"]), cid))

        if status in ("CANCELLED", "REJECTED"):
            if side == "BUY" and reserva:
                return self._tag("RELEASE", self.release(order_id, cid))
            return Result(200, {"action": "NONE", "detail": "La orden no tenía fondos reservados"})

        if status == "EXECUTED":
            if order.get("executionPrice") is None:
                raise WalletError(400, "VALIDATION_ERROR", "Una orden EXECUTED requiere executionPrice")
            precio = to_cents(order["executionPrice"])
            if side == "BUY" and reserva:
                return self._tag("SETTLE", self.settle(order_id, precio, order["quantity"], cid))
            importe = precio * order["quantity"]
            if side == "BUY":
                return self._tag("DEBIT", self.debit(order_id, user_id, importe, cid))
            return self._tag("CREDIT", self.credit(order_id, user_id, importe, cid))

        # Venta PENDING: lo que se aparta son títulos y eso le corresponde a Portfolio, no a Wallet.
        return Result(200, {"action": "NONE", "detail": "Wallet no interviene en una venta pendiente"})

    @staticmethod
    def _tag(action: str, result: Result) -> Result:
        result.body = {"action": action, **result.body}
        return result
