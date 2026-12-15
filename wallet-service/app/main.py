"""Wallet Service de StockMarket 2.0 (estudiante 4): saldo disponible, saldo reservado y movimientos.

Rutas públicas (``/api/v1/wallet``) para el usuario con su JWT y rutas internas (``/internal/v1/wallet``) para Order,
protegidas con el scope ``wallet:write``. El gateway no debe exponer ``/internal/**``.
"""

import logging
import sys
import time
import uuid
from datetime import datetime, timedelta, timezone
from typing import Annotated, Literal

import jwt
from fastapi import Depends, FastAPI, Query, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field, condecimal

from app.config import ADMIN_ID, ANA_ID, BRUNO_ID, Settings
from app.db import Database
from app.errors import forbidden, install_handlers
from app.security import Principal, TokenVerifier, is_admin, require_scope, require_user
from app.service import Result, WalletService, to_cents

log = logging.getLogger("wallet")

Money = condecimal(gt=0, max_digits=14, decimal_places=2)
OrderId = Annotated[str, Field(min_length=1, max_length=100)]
Symbol = Annotated[str, Field(pattern=r"^[A-Z]{1,10}$")]

# Quién puede llamar a cada ruta: el usuario con su JWT o un servicio con el scope indicado.
User = Annotated[Principal, Depends(require_user)]
Writer = Annotated[Principal, Depends(require_scope("write_scope"))]
Reader = Annotated[Principal, Depends(require_scope("read_scope", "write_scope"))]
EventReader = Annotated[Principal, Depends(require_scope("events_scope"))]


# ------------------------------------------------------------------ cuerpos de las solicitudes

class OpenAccountRequest(BaseModel):
    initialBalance: condecimal(ge=0, max_digits=14, decimal_places=2) | None = None


class ReserveRequest(BaseModel):
    orderId: OrderId
    userId: uuid.UUID
    symbol: Symbol
    quantity: int = Field(gt=0)
    estimatedAmount: Money
    side: Literal["BUY"] = "BUY"


class SettleRequest(BaseModel):
    executionPrice: Money
    quantity: int | None = Field(default=None, gt=0)


class DirectMovementRequest(BaseModel):
    orderId: OrderId
    userId: uuid.UUID
    amount: Money


class OrderUpdate(BaseModel):
    """Exactamente los campos del contrato Order → Wallet del PDF, más executionPrice al ejecutarse."""
    orderId: OrderId
    userId: uuid.UUID
    side: Literal["BUY", "SELL"]
    symbol: Symbol
    quantity: int = Field(gt=0)
    estimatedAmount: Money | None = None
    executionPrice: Money | None = None
    status: Literal["PENDING", "EXECUTED", "CANCELLED", "REJECTED"]


# ------------------------------------------------------------------ utilidades

def respond(result: Result) -> JSONResponse:
    headers = {"Idempotent-Replayed": "true"} if result.replayed else {}
    return JSONResponse(status_code=result.status, content=result.body, headers=headers)


def cid(request: Request) -> str:
    return request.state.correlation_id


def configure_logging() -> None:
    if not log.handlers:
        h = logging.StreamHandler(sys.stdout)
        h.setFormatter(logging.Formatter("%(asctime)s wallet  %(message)s", "%H:%M:%S"))
        log.addHandler(h)
        log.setLevel(logging.INFO)
        log.propagate = False


def seed_local(service: WalletService, settings: Settings) -> None:
    """Solo perfil local: carteras de Ana y Bruno con el saldo inicial. Repetirlo no duplica nada."""
    for user in (ANA_ID, BRUNO_ID):
        service.open_account(user, to_cents(settings.initial_balance), "seed-local")


# ------------------------------------------------------------------ aplicación

def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    settings.validate()
    configure_logging()

    db = Database(settings.db_path)
    service = WalletService(db)
    if settings.is_local:
        seed_local(service, settings)

    app = FastAPI(title="Wallet Service — StockMarket 2.0", version="0.1.0",
                  description="Saldo disponible, saldo reservado para órdenes limitadas y movimientos.")
    app.state.settings, app.state.db, app.state.service = settings, db, service
    app.state.verifier = TokenVerifier(settings)
    install_handlers(app)

    @app.middleware("http")
    async def correlation(request: Request, call_next):
        # El mismo X-Correlation-ID que usaba el proyecto intermedio para seguir una operación entre servicios.
        valor = request.headers.get("X-Correlation-ID") or uuid.uuid4().hex[:12]
        request.state.correlation_id = valor
        inicio = time.perf_counter()
        resp = await call_next(request)
        resp.headers["X-Correlation-ID"] = valor
        if not request.url.path.startswith("/actuator"):
            log.info("[%s] %s %s -> %s (%.0f ms)", valor, request.method, request.url.path, resp.status_code,
                     (time.perf_counter() - inicio) * 1000)
        return resp

    def own_or_admin(request: Request, p: Principal, user_id: uuid.UUID) -> str:
        if str(user_id) != p.user_id and not is_admin(request, p):
            raise forbidden("Solo puedes consultar tu propia cartera")
        return str(user_id)

    # ---------------------------------------------------------- públicas (usuario)

    @app.get("/api/v1/wallet/me", tags=["Usuario"], summary="Saldo disponible y reservado del usuario del token")
    def my_wallet(p: User):
        return service.account_view(service.get_account(p.user_id))

    @app.get("/api/v1/wallet/me/movements", tags=["Usuario"], summary="Historial de movimientos (más recientes primero)")
    def my_movements(p: User, limit: int = Query(100, ge=1, le=500)):
        return {"userId": p.user_id, "movements": service.list_movements(p.user_id, limit)}

    @app.get("/api/v1/wallet/me/reservations", tags=["Usuario"], summary="Reservas del usuario")
    def my_reservations(p: User, status: Literal["ACTIVE", "RELEASED", "SETTLED"] | None = None):
        service.get_account(p.user_id)
        return {"userId": p.user_id, "reservations": service.list_reservations(p.user_id, status)}

    @app.get("/api/v1/wallet/accounts/{user_id}", tags=["Usuario"], summary="Cartera de un usuario (ADMIN o el propio)")
    def account(user_id: uuid.UUID, request: Request, p: User):
        return service.account_view(service.get_account(own_or_admin(request, p, user_id)))

    @app.get("/api/v1/wallet/accounts/{user_id}/movements", tags=["Usuario"],
             summary="Movimientos de un usuario (ADMIN o el propio)")
    def account_movements(user_id: uuid.UUID, request: Request, p: User, limit: int = Query(100, ge=1, le=500)):
        uid = own_or_admin(request, p, user_id)
        return {"userId": uid, "movements": service.list_movements(uid, limit)}

    # ---------------------------------------------------------- internas (Order Service)

    @app.put("/internal/v1/wallet/accounts/{user_id}", tags=["Interno"],
             summary="Abrir cartera (idempotente: 201 la primera vez, 200 después)")
    def open_account(user_id: uuid.UUID, request: Request, _: Writer, body: OpenAccountRequest | None = None):
        inicial = body.initialBalance if body and body.initialBalance is not None else settings.initial_balance
        return respond(service.open_account(str(user_id), to_cents(inicial), cid(request)))

    @app.post("/internal/v1/wallet/reservations", tags=["Interno"], status_code=201,
              summary="Reservar fondos al registrar una orden limitada de compra")
    def reserve(body: ReserveRequest, request: Request, _: Writer):
        return respond(service.reserve(body.orderId, str(body.userId), body.symbol, body.quantity,
                                       to_cents(body.estimatedAmount), cid(request)))

    @app.get("/internal/v1/wallet/reservations/{order_id}", tags=["Interno"], summary="Consultar una reserva")
    def get_reservation(order_id: str, _: Reader):
        return service._with_account(service.get_reservation(order_id))

    @app.post("/internal/v1/wallet/reservations/{order_id}/release", tags=["Interno"],
              summary="Liberar la reserva de una orden cancelada o rechazada")
    def release(order_id: str, request: Request, _: Writer):
        return respond(service.release(order_id, cid(request)))

    @app.post("/internal/v1/wallet/reservations/{order_id}/settle", tags=["Interno"],
              summary="Cobrar una orden limitada ejecutada y liberar el sobrante")
    def settle(order_id: str, body: SettleRequest, request: Request, _: Writer):
        return respond(service.settle(order_id, to_cents(body.executionPrice), body.quantity, cid(request)))

    @app.post("/internal/v1/wallet/debits", tags=["Interno"], status_code=201,
              summary="Cargo directo de una orden de mercado")
    def debit(body: DirectMovementRequest, request: Request, _: Writer):
        return respond(service.debit(body.orderId, str(body.userId), to_cents(body.amount), cid(request)))

    @app.post("/internal/v1/wallet/credits", tags=["Interno"], status_code=201,
              summary="Abono por una venta ejecutada")
    def credit(body: DirectMovementRequest, request: Request, _: Writer):
        return respond(service.credit(body.orderId, str(body.userId), to_cents(body.amount), cid(request)))

    @app.post("/internal/v1/wallet/order-updates", tags=["Interno"],
              summary="Aplicar un cambio de estado de una orden (contrato Order → Wallet)")
    def order_update(body: OrderUpdate, request: Request, _: Writer):
        datos = body.model_dump()
        datos["userId"] = str(body.userId)
        return respond(service.apply_order_update(datos, cid(request)))

    @app.get("/internal/v1/wallet/events", tags=["Interno"],
             summary="Feed de eventos de Wallet (mismo formato que el feed de Market)")
    def events(_: EventReader, after: int = Query(0, ge=0), limit: int = Query(100, ge=1, le=500),
               type: str | None = Query(None, pattern=r"^[A-Z_]+$")):
        return service.events(after, limit, type)

    # ---------------------------------------------------------- operación

    @app.get("/actuator/health", tags=["Operación"])
    def health():
        db.one("SELECT 1 AS ok")
        return {"status": "UP"}

    if settings.is_local:
        @app.post("/dev/tokens", tags=["Solo local"], summary="Simula al emisor de tokens (solo perfil local)")
        def dev_tokens(sub: str = "local-ana", userId: uuid.UUID | None = None, roles: str = "INVERSIONISTA",
                       scope: str | None = None, aud: str | None = None, ttlSeconds: int = Query(3600, ge=1, le=86400)):
            por_defecto = {"local-ana": ANA_ID, "local-bruno": BRUNO_ID, "local-admin": ADMIN_ID}
            ahora = datetime.now(timezone.utc)
            claims = {"iss": settings.issuer, "sub": sub, "aud": [aud or settings.audiences[0]],
                      "iat": ahora, "exp": ahora + timedelta(seconds=ttlSeconds)}
            uid = str(userId) if userId else por_defecto.get(sub)
            if uid:
                claims[settings.user_id_claim] = uid
                claims[settings.roles_claim] = [r.strip().upper() for r in roles.split(",") if r.strip()]
            if scope:
                claims["scope"] = scope
            token = jwt.encode(claims, settings.jwt_secret, algorithm="HS256")
            visibles = {k: (v.isoformat() if isinstance(v, datetime) else v) for k, v in claims.items()}
            return {"access_token": token, "token_type": "Bearer", "claims": visibles}

    return app


def run() -> None:
    import uvicorn
    settings = Settings.from_env()
    uvicorn.run(create_app(settings), host="0.0.0.0", port=settings.port, log_level="warning")


if __name__ == "__main__":
    run()
