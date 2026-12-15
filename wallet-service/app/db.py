"""Acceso a SQLite, heredado del Wallet del proyecto intermedio.

Se conserva la misma idea: una sola conexión protegida por un candado y transacciones ``BEGIN IMMEDIATE``, que
toman el bloqueo de escritura desde el inicio. Así, leer el saldo, validarlo y modificarlo ocurre como un solo paso
y dos solicitudes simultáneas nunca ven el mismo saldo "viejo".

El dinero se guarda en centavos (enteros) para no arrastrar errores de redondeo de los números flotantes.
"""

from __future__ import annotations

import sqlite3
import threading
from contextlib import contextmanager
from pathlib import Path

SCHEMA = """
CREATE TABLE IF NOT EXISTS accounts (
    user_id         TEXT PRIMARY KEY,
    available_cents INTEGER NOT NULL CHECK (available_cents >= 0),
    reserved_cents  INTEGER NOT NULL CHECK (reserved_cents >= 0),
    created_at      TEXT NOT NULL,
    updated_at      TEXT NOT NULL
);

-- Una reserva por orden. El estado solo puede avanzar de ACTIVE a RELEASED o a SETTLED, nunca regresar.
CREATE TABLE IF NOT EXISTS reservations (
    order_id        TEXT PRIMARY KEY,
    user_id         TEXT NOT NULL REFERENCES accounts(user_id),
    symbol          TEXT NOT NULL,
    quantity        INTEGER NOT NULL CHECK (quantity > 0),
    amount_cents    INTEGER NOT NULL CHECK (amount_cents > 0),
    status          TEXT NOT NULL CHECK (status IN ('ACTIVE', 'RELEASED', 'SETTLED')),
    execution_price_cents INTEGER,
    settled_cents   INTEGER,
    created_at      TEXT NOT NULL,
    updated_at      TEXT NOT NULL
);

-- Historial auditable. idempotency_key = TIPO:orderId impide registrar dos veces el mismo movimiento.
CREATE TABLE IF NOT EXISTS movements (
    movement_id     TEXT PRIMARY KEY,
    idempotency_key TEXT NOT NULL UNIQUE,
    user_id         TEXT NOT NULL REFERENCES accounts(user_id),
    order_id        TEXT,
    type            TEXT NOT NULL CHECK (type IN ('DEPOSIT', 'RESERVE', 'RELEASE', 'DEBIT', 'CREDIT')),
    amount_cents    INTEGER NOT NULL CHECK (amount_cents > 0),
    available_after_cents INTEGER NOT NULL,
    reserved_after_cents  INTEGER NOT NULL,
    correlation_id  TEXT,
    created_at      TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_movements_user ON movements(user_id, created_at);

-- Outbox: cada evento se escribe en la misma transacción que el cambio de saldo (mismo patrón que Market).
CREATE TABLE IF NOT EXISTS wallet_events (
    sequence        INTEGER PRIMARY KEY AUTOINCREMENT,
    event_id        TEXT NOT NULL UNIQUE,
    event_type      TEXT NOT NULL,
    occurred_at     TEXT NOT NULL,
    data            TEXT NOT NULL
);
"""


class Database:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        self.con = sqlite3.connect(path, check_same_thread=False, isolation_level=None, timeout=10)
        self.con.row_factory = sqlite3.Row
        self.con.execute("PRAGMA journal_mode=WAL")
        self.con.execute("PRAGMA foreign_keys=ON")
        self.lock = threading.RLock()
        self.con.executescript(SCHEMA)

    def one(self, sql: str, *args):
        with self.lock:
            row = self.con.execute(sql, args).fetchone()
        return dict(row) if row else None

    def all(self, sql: str, *args):
        with self.lock:
            return [dict(r) for r in self.con.execute(sql, args).fetchall()]

    def execute(self, sql: str, *args):
        with self.lock:
            return self.con.execute(sql, args)

    @contextmanager
    def transaction(self):
        """Todo o nada: si algo falla dentro del bloque, se revierte completo."""
        with self.lock:
            self.con.execute("BEGIN IMMEDIATE")
            try:
                yield self
                self.con.execute("COMMIT")
            except BaseException:
                self.con.execute("ROLLBACK")
                raise

    def close(self) -> None:
        self.con.close()
