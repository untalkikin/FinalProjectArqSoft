"""Utilidades comunes de las pruebas.

Cada prueba arranca su propio Wallet en el perfil ``local`` con una base SQLite temporal, así que ninguna depende de
otra ni toca ``data/wallet.db``. Los tokens se firman igual que ``/dev/tokens`` del User Service y del Market Service.
"""

from datetime import datetime, timedelta, timezone

import jwt
import pytest
from fastapi.testclient import TestClient

from app.config import ADMIN_ID, ANA_ID, BRUNO_ID, Settings
from app.main import create_app

SECRET = "local-dev-secret-change-me-0123456789abcdef"
ISS, AUD = "stockmarket-local", "stockmarket"


def make_token(sub="local-ana", user_id=ANA_ID, roles=("INVERSIONISTA",), scope=None, aud=AUD, iss=ISS,
               ttl=3600, secret=SECRET, extra=None):
    ahora = datetime.now(timezone.utc)
    claims = {"iss": iss, "sub": sub, "aud": [aud], "iat": ahora, "exp": ahora + timedelta(seconds=ttl)}
    if user_id is not None:
        claims["user_id"] = user_id
        claims["roles"] = list(roles)
    if scope:
        claims["scope"] = scope
    claims.update(extra or {})
    return jwt.encode(claims, secret, algorithm="HS256")


def bearer(token):
    return {"Authorization": f"Bearer {token}"}


ANA = bearer(make_token())
BRUNO = bearer(make_token(sub="local-bruno", user_id=BRUNO_ID))
ADMIN = bearer(make_token(sub="local-admin", user_id=ADMIN_ID, roles=("ADMIN",)))
ORDER = bearer(make_token(sub="order-service", user_id=None, scope="wallet:write"))
EVENTS = bearer(make_token(sub="analytics-service", user_id=None, scope="wallet:events:read"))


def local_settings(tmp_path, **cambios):
    base = dict(profile="local", db_path=tmp_path / "wallet.db", jwt_secret=SECRET, issuer=ISS, audiences=[AUD])
    base.update(cambios)
    return Settings(**base)


@pytest.fixture
def client(tmp_path):
    app = create_app(local_settings(tmp_path))
    with TestClient(app) as c:
        yield c
    app.state.db.close()


def reserve(client, order_id, amount, user_id=ANA_ID, quantity=10, symbol="AAPL"):
    return client.post("/internal/v1/wallet/reservations", headers=ORDER,
                       json={"orderId": order_id, "userId": user_id, "symbol": symbol,
                             "quantity": quantity, "estimatedAmount": amount})


def wallet(client, headers=ANA):
    r = client.get("/api/v1/wallet/me", headers=headers)
    assert r.status_code == 200, r.text
    return r.json()


def movements(client, headers=ANA):
    return client.get("/api/v1/wallet/me/movements", headers=headers).json()["movements"]
