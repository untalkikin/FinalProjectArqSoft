"""Configuración del Wallet Service.

Todo llega por variables de entorno, con los mismos nombres que usan el User Service y el Market Service,
para que un token emitido por cualquiera de ellos en el perfil ``local`` sirva también aquí.
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from decimal import Decimal
from pathlib import Path

LOCAL_PROFILE = "local"

# Usuarios de prueba: los mismos UUID que siembran el User Service y el Market Service.
ANA_ID = "11111111-1111-4111-8111-111111111111"
BRUNO_ID = "22222222-2222-4222-8222-222222222222"
ADMIN_ID = "33333333-3333-4333-8333-333333333333"


def _lista(valor: str) -> list[str]:
    return [v.strip() for v in valor.replace(" ", ",").split(",") if v.strip()]


@dataclass(frozen=True)
class Settings:
    profile: str = ""
    port: int = 8085
    db_path: Path = Path("data/wallet.db")

    jwt_secret: str = ""
    jwk_set_uri: str = ""
    issuer: str = ""
    audiences: list[str] = field(default_factory=list)
    user_id_claim: str = "user_id"
    roles_claim: str = "roles"
    admin_role: str = "ADMIN"

    # Scopes de los tokens de servicio. Order necesita "write"; quien solo consulta, "read".
    write_scope: str = "wallet:write"
    read_scope: str = "wallet:read"
    events_scope: str = "wallet:events:read"

    initial_balance: Decimal = Decimal("100000.00")

    @property
    def is_local(self) -> bool:
        return self.profile == LOCAL_PROFILE

    @staticmethod
    def from_env() -> "Settings":
        perfil = os.getenv("WALLET_PROFILE", os.getenv("SPRING_PROFILES_ACTIVE", ""))
        local = perfil == LOCAL_PROFILE
        return Settings(
            profile=perfil,
            port=int(os.getenv("SERVER_PORT", "8085")),
            db_path=Path(os.getenv("WALLET_DB_PATH", "data/wallet.db")),
            jwt_secret=os.getenv("JWT_SECRET", "local-dev-secret-change-me-0123456789abcdef" if local else ""),
            jwk_set_uri=os.getenv("JWT_JWK_SET_URI", ""),
            issuer=os.getenv("JWT_ISSUER", "stockmarket-local" if local else ""),
            audiences=_lista(os.getenv("JWT_AUDIENCES", "stockmarket" if local else "")),
            user_id_claim=os.getenv("IDENTITY_USER_ID_CLAIM", "user_id"),
            roles_claim=os.getenv("ROLES_CLAIM", "roles"),
            admin_role=os.getenv("ADMIN_ROLE", "ADMIN").upper(),
            write_scope=os.getenv("WALLET_WRITE_SCOPE", "wallet:write"),
            read_scope=os.getenv("WALLET_READ_SCOPE", "wallet:read"),
            events_scope=os.getenv("WALLET_EVENTS_SCOPE", "wallet:events:read"),
            initial_balance=Decimal(os.getenv("WALLET_INITIAL_BALANCE", "100000.00")),
        )

    def validate(self) -> None:
        """Se niega a arrancar con una configuración insegura, igual que los servicios en Java."""
        if not self.issuer or not self.audiences:
            raise RuntimeError("Faltan JWT_ISSUER o JWT_AUDIENCES: el servicio no puede validar tokens")
        if self.is_local:
            if not self.jwk_set_uri and len(self.jwt_secret.encode()) < 32:
                raise RuntimeError("JWT_SECRET debe tener al menos 32 bytes")
            return
        if self.jwt_secret:
            raise RuntimeError("JWT_SECRET (HS256) solo se acepta con el perfil local")
        if not self.jwk_set_uri:
            raise RuntimeError("Fuera del perfil local se requiere JWT_JWK_SET_URI (RS256)")
