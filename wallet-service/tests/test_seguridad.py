"""Autenticación y autorización con las mismas reglas de JWT que el User Service y el Market Service."""

import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from tests.conftest import (ADMIN, ANA, ANA_ID, BRUNO, BRUNO_ID, EVENTS, ORDER, bearer, local_settings, make_token,
                            reserve)


def test_sin_token_responde_401_con_problem_json(client):
    r = client.get("/api/v1/wallet/me")
    assert r.status_code == 401
    assert r.headers["content-type"].startswith("application/problem+json")
    assert r.headers["WWW-Authenticate"].startswith("Bearer")
    assert r.json()["code"] == "UNAUTHENTICATED"


@pytest.mark.parametrize("token", [
    "esto-no-es-un-jwt",
    make_token(aud="portfolio-api"),
    make_token(iss="otro-emisor"),
    make_token(ttl=-120),
    make_token(secret="otro-secreto-de-mas-de-32-bytes-0123456789"),
    make_token(extra={"user_id": "no-es-uuid"}),
])
def test_tokens_invalidos_responden_401(client, token):
    r = client.get("/api/v1/wallet/me", headers=bearer(token))
    assert r.status_code == 401 and r.json()["code"] == "UNAUTHENTICATED"


def test_inversionista_no_puede_usar_las_rutas_internas(client):
    """Escenario: usuario sin permiso → el endpoint protegido rechaza la petición."""
    r = client.post("/internal/v1/wallet/reservations", headers=ANA,
                    json={"orderId": "x", "userId": ANA_ID, "symbol": "AAPL", "quantity": 1, "estimatedAmount": 1})
    assert r.status_code == 403 and r.json()["code"] == "FORBIDDEN"
    assert client.get("/api/v1/wallet/me", headers=ANA).json()["reserved"] == 0.0


def test_scope_de_lectura_no_permite_escribir(client):
    lector = bearer(make_token(sub="portfolio-service", user_id=None, scope="wallet:read"))
    reserve(client, "ord-1", 100)
    assert client.get("/internal/v1/wallet/reservations/ord-1", headers=lector).status_code == 200
    assert client.post("/internal/v1/wallet/reservations/ord-1/release", headers=lector).status_code == 403


def test_feed_de_eventos_requiere_su_scope(client):
    assert client.get("/internal/v1/wallet/events", headers=ORDER).status_code == 403
    assert client.get("/internal/v1/wallet/events", headers=ANA).status_code == 403
    assert client.get("/internal/v1/wallet/events", headers=EVENTS).status_code == 200


def test_token_de_servicio_no_identifica_a_un_usuario(client):
    r = client.get("/api/v1/wallet/me", headers=ORDER)
    assert r.status_code == 403 and r.json()["code"] == "USER_ID_REQUIRED"


def test_un_usuario_no_ve_la_cartera_de_otro(client):
    r = client.get(f"/api/v1/wallet/accounts/{ANA_ID}", headers=BRUNO)
    assert r.status_code == 403 and r.json()["code"] == "FORBIDDEN"
    assert client.get(f"/api/v1/wallet/accounts/{ANA_ID}/movements", headers=BRUNO).status_code == 403


def test_el_usuario_ve_la_suya_y_admin_ve_cualquiera(client):
    assert client.get(f"/api/v1/wallet/accounts/{BRUNO_ID}", headers=BRUNO).status_code == 200
    r = client.get(f"/api/v1/wallet/accounts/{ANA_ID}", headers=ADMIN)
    assert r.status_code == 200 and r.json()["userId"] == ANA_ID


def test_roles_como_texto_y_con_prefijo_tambien_se_reconocen(client):
    admin_texto = bearer(make_token(sub="x", user_id="33333333-3333-4333-8333-333333333333", roles=(),
                                    extra={"roles": "role_admin, otro"}))
    assert client.get(f"/api/v1/wallet/accounts/{ANA_ID}", headers=admin_texto).status_code == 200


def test_dev_tokens_emite_tokens_validos(client):
    token = client.post("/dev/tokens?sub=local-bruno").json()["access_token"]
    assert client.get("/api/v1/wallet/me", headers=bearer(token)).json()["userId"] == BRUNO_ID
    servicio = client.post("/dev/tokens?sub=order-service&scope=wallet:write").json()["access_token"]
    assert "user_id" not in jwt.decode(servicio, options={"verify_signature": False})


# ------------------------------------------------------------------ configuración y modo JWKS (integración)

def test_fuera_de_local_no_arranca_sin_jwks_ni_acepta_secreto(tmp_path):
    with pytest.raises(RuntimeError, match="JWT_JWK_SET_URI"):
        create_app(Settings(profile="", db_path=tmp_path / "w.db", issuer="i", audiences=["a"]))
    with pytest.raises(RuntimeError, match="solo se acepta con el perfil local"):
        create_app(Settings(profile="", db_path=tmp_path / "w.db", issuer="i", audiences=["a"],
                            jwt_secret="x" * 40, jwk_set_uri="http://x"))
    with pytest.raises(RuntimeError, match="JWT_ISSUER"):
        create_app(Settings(profile="local", db_path=tmp_path / "w.db", jwt_secret="x" * 40))
    with pytest.raises(RuntimeError, match="32 bytes"):
        create_app(local_settings(tmp_path, jwt_secret="corto"))


@pytest.fixture
def jwks_server():
    """Un emisor de prueba que publica su JWKS por HTTP, como lo hará el emisor real."""
    clave = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    jwk = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(clave.public_key()))
    jwk.update({"kid": "test-key", "use": "sig", "alg": "RS256"})
    cuerpo = json.dumps({"keys": [jwk]}).encode()

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(cuerpo)

        def log_message(self, *args):
            pass

    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield clave, f"http://127.0.0.1:{server.server_port}/jwks.json"
    server.shutdown()


def test_modo_jwks_acepta_rs256_y_rechaza_hs256(tmp_path, jwks_server):
    clave, uri = jwks_server
    settings = Settings(profile="", db_path=tmp_path / "w.db", issuer="https://auth.test",
                        audiences=["stockmarket"], jwk_set_uri=uri)
    app = create_app(settings)
    claims = {"iss": "https://auth.test", "sub": "auth|123", "aud": "stockmarket", "exp": 4102444800,
              "scope": "wallet:write"}
    rs256 = jwt.encode(claims, clave, algorithm="RS256", headers={"kid": "test-key"})
    hs256 = jwt.encode(claims, "x" * 40, algorithm="HS256", headers={"kid": "test-key"})
    with TestClient(app) as c:
        r = c.put(f"/internal/v1/wallet/accounts/{ANA_ID}", headers=bearer(rs256))
        assert r.status_code == 201
        r = c.put(f"/internal/v1/wallet/accounts/{BRUNO_ID}", headers=bearer(hs256))
        assert r.status_code == 401
        assert c.post("/dev/tokens").status_code == 404   # /dev/tokens no existe fuera de local
    app.state.db.close()
