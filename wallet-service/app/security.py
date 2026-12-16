"""Validación del JWT con las mismas reglas que el User Service y el Market Service.

- Firma: HS256 con ``JWT_SECRET`` solo en el perfil ``local``; RS256 contra el JWKS del emisor en integración.
  La lista de algoritmos se fija según el modo, así que un token HS256 nunca se acepta en modo JWKS.
- ``exp`` y ``nbf`` con 60 s de tolerancia, ``iss`` exacto y ``aud`` que contenga alguna audiencia aceptada.
- ``user_id``: si viene, debe ser un UUID. Es la clave del usuario en todo StockMarket.
- Roles en el claim ``roles`` (lista o texto separado por comas) y scopes en ``scope``/``scp``.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass
from functools import cached_property

import jwt
from fastapi import Request

from app.config import Settings
from app.errors import WalletError, forbidden, unauthenticated


@dataclass(frozen=True)
class Principal:
    subject: str
    user_id: str | None
    roles: frozenset[str]
    scopes: frozenset[str]

    def has_scope(self, scope: str) -> bool:
        return scope in self.scopes


def _as_uuid(value) -> str | None:
    try:
        return str(uuid.UUID(str(value)))
    except (ValueError, TypeError, AttributeError):
        return None


def _roles(claim) -> frozenset[str]:
    if isinstance(claim, (list, tuple)):
        raw = [str(v) for v in claim]
    elif isinstance(claim, str):
        raw = claim.replace(" ", ",").split(",")
    else:
        raw = []
    limpios = (r.strip().upper() for r in raw)
    return frozenset(r.removeprefix("ROLE_") for r in limpios if r and r != "ROLE_")


def _scopes(claims: dict) -> frozenset[str]:
    valor = claims.get("scope", claims.get("scp"))
    if isinstance(valor, str):
        return frozenset(valor.split())
    if isinstance(valor, (list, tuple)):
        return frozenset(str(v) for v in valor)
    return frozenset()


class TokenVerifier:
    def __init__(self, settings: Settings):
        self.settings = settings

    @cached_property
    def _jwks(self) -> jwt.PyJWKClient:
        return jwt.PyJWKClient(self.settings.jwk_set_uri, cache_keys=True)

    def verify(self, token: str) -> Principal:
        s = self.settings
        try:
            if s.jwk_set_uri:
                key, algoritmos = self._jwks.get_signing_key_from_jwt(token).key, ["RS256"]
            else:
                key, algoritmos = s.jwt_secret, ["HS256"]
            claims = jwt.decode(token, key, algorithms=algoritmos, audience=s.audiences, issuer=s.issuer,
                                leeway=60, options={"require": ["exp", "iss", "sub"]})
        except jwt.PyJWTError as exc:
            raise unauthenticated(f"Token inválido: {exc}") from exc

        user_id = None
        if s.user_id_claim in claims:
            user_id = _as_uuid(claims[s.user_id_claim])
            if user_id is None:
                raise unauthenticated(f"El claim {s.user_id_claim} no es un UUID")
        elif _as_uuid(claims["sub"]):
            # Modo alternativo acordado con el User Service: sub es el UUID interno.
            user_id = _as_uuid(claims["sub"])

        return Principal(subject=str(claims["sub"]), user_id=user_id,
                         roles=_roles(claims.get(s.roles_claim)), scopes=_scopes(claims))


# --- Dependencias de FastAPI -------------------------------------------------------------------------------------

def current_principal(request: Request) -> Principal:
    cabecera = request.headers.get("Authorization", "")
    tipo, _, token = cabecera.partition(" ")
    if tipo.lower() != "bearer" or not token.strip():
        raise unauthenticated()
    return request.app.state.verifier.verify(token.strip())


def require_user(request: Request) -> Principal:
    """Rutas del cliente: el token debe identificar a un usuario (claim user_id)."""
    p = current_principal(request)
    if p.user_id is None:
        claim = request.app.state.settings.user_id_claim
        raise WalletError(403, "USER_ID_REQUIRED", f"El token no identifica a un usuario (falta {claim})")
    return p


def is_admin(request: Request, p: Principal) -> bool:
    return request.app.state.settings.admin_role in p.roles


def require_scope(*scopes: str):
    """Rutas internas: el token de servicio debe traer alguno de los scopes indicados."""
    def dependencia(request: Request) -> Principal:
        p = current_principal(request)
        settings = request.app.state.settings
        aceptados = [getattr(settings, s) for s in scopes]
        if not any(p.has_scope(s) for s in aceptados):
            raise forbidden(f"Se requiere el scope {' o '.join(aceptados)}")
        return p
    return dependencia
