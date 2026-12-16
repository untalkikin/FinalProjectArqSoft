"""Errores con el formato común del equipo: RFC 9457 (``application/problem+json``) más un ``code`` estable.

Es la misma convención que usan el User Service y el Market Service, así que Order puede tratar los errores de
los tres módulos con el mismo código.
"""

from __future__ import annotations

import logging
import sqlite3
from http import HTTPStatus

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

TYPE_PREFIX = "https://stockmarket.example/problems/"
log = logging.getLogger("wallet")


class WalletError(Exception):
    def __init__(self, status: int, code: str, detail: str, headers: dict | None = None, **extra):
        super().__init__(detail)
        self.status = status
        self.code = code
        self.detail = detail
        self.headers = headers or {}
        self.extra = extra


def problem(status: int, code: str, detail: str, instance: str, headers: dict | None = None, **extra) -> JSONResponse:
    body = {
        "type": TYPE_PREFIX + code.lower().replace("_", "-"),
        "title": HTTPStatus(status).phrase,
        "status": status,
        "detail": detail,
        "instance": instance,
        "code": code,
        **extra,
    }
    return JSONResponse(status_code=status, content=body, media_type="application/problem+json", headers=headers)


# Atajos para los errores de negocio que más se repiten.
def unauthenticated(detail: str = "Se requiere un token Bearer válido") -> WalletError:
    return WalletError(401, "UNAUTHENTICATED", detail, headers={"WWW-Authenticate": "Bearer"})


def forbidden(detail: str = "El token no tiene el permiso requerido para este recurso") -> WalletError:
    return WalletError(403, "FORBIDDEN", detail,
                       headers={"WWW-Authenticate": 'Bearer error="insufficient_scope"'})


def install_handlers(app: FastAPI) -> None:
    @app.exception_handler(WalletError)
    async def _negocio(request: Request, exc: WalletError):
        return problem(exc.status, exc.code, exc.detail, request.url.path, exc.headers, **exc.extra)

    @app.exception_handler(RequestValidationError)
    async def _validacion(request: Request, exc: RequestValidationError):
        # FastAPI respondería 422; el equipo acordó 400 VALIDATION_ERROR con la lista de campos.
        errores = [{"field": ".".join(str(p) for p in e["loc"] if p != "body"), "message": e["msg"]}
                   for e in exc.errors()]
        return problem(400, "VALIDATION_ERROR", "La solicitud no es válida", request.url.path, errors=errores)

    @app.exception_handler(StarletteHTTPException)
    async def _http(request: Request, exc: StarletteHTTPException):
        code = {404: "NOT_FOUND", 405: "METHOD_NOT_ALLOWED", 400: "BAD_REQUEST"}.get(exc.status_code, "HTTP_ERROR")
        return problem(exc.status_code, code, str(exc.detail), request.url.path)

    @app.exception_handler(sqlite3.OperationalError)
    async def _bd(request: Request, exc: sqlite3.OperationalError):
        # La transacción ya se revirtió en Database.transaction(): no queda nada a medias.
        log.error("Base de datos no disponible: %s", exc)
        return problem(503, "SERVICE_UNAVAILABLE",
                       "La base de datos de Wallet no está disponible; no se confirmó ninguna operación",
                       request.url.path)

    @app.exception_handler(Exception)
    async def _inesperado(request: Request, exc: Exception):
        log.exception("Error inesperado")
        return problem(500, "INTERNAL_ERROR", "Error inesperado", request.url.path)
