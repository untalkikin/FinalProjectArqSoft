"""Concurrencia, fallos a mitad de una operación y validaciones de entrada."""

import sqlite3
from concurrent.futures import ThreadPoolExecutor

from tests.conftest import ORDER, movements, reserve, wallet


def test_veinte_reservas_simultaneas_nunca_dejan_saldo_negativo(client):
    """Con $100,000 solo caben 10 reservas de $10,000: las otras 10 deben rechazarse."""
    with ThreadPoolExecutor(max_workers=20) as pool:
        codigos = list(pool.map(lambda i: reserve(client, f"ord-{i}", 10000.00).status_code, range(20)))

    assert sorted(codigos) == [201] * 10 + [409] * 10
    w = wallet(client)
    assert (w["available"], w["reserved"], w["total"]) == (0.0, 100000.0, 100000.0)


def test_la_misma_reserva_enviada_dieciseis_veces_a_la_vez_se_registra_una(client):
    with ThreadPoolExecutor(max_workers=16) as pool:
        codigos = list(pool.map(lambda _: reserve(client, "ord-dup", 1050.00).status_code, range(16)))

    assert codigos.count(201) == 1 and codigos.count(200) == 15
    assert wallet(client)["reserved"] == 1050.0
    assert [m["type"] for m in movements(client)].count("RESERVE") == 1


def test_cancelar_y_ejecutar_a_la_vez_gana_solo_una(client):
    reserve(client, "ord-1", 1050.00)

    def cancelar():
        return client.post("/internal/v1/wallet/reservations/ord-1/release", headers=ORDER).status_code

    def ejecutar():
        return client.post("/internal/v1/wallet/reservations/ord-1/settle", headers=ORDER,
                           json={"executionPrice": 104.00}).status_code

    with ThreadPoolExecutor(max_workers=2) as pool:
        futuros = [pool.submit(cancelar), pool.submit(ejecutar)]
        resultados = sorted(f.result() for f in futuros)

    assert resultados == [200, 409]
    w = wallet(client)
    assert w["reserved"] == 0.0 and w["available"] in (100000.0, 98960.0)


def test_fallo_a_mitad_de_la_reserva_no_deja_cambios_parciales(client, monkeypatch):
    """Escenario: servicio no disponible → se informa el error y no se confirma una operación incompleta.

    La base falla justo después de mover el saldo y antes de registrar el movimiento. La transacción completa se
    revierte: ni saldo apartado, ni reserva, ni movimiento.
    """
    servicio = client.app.state.service

    def falla(*args, **kwargs):
        raise sqlite3.OperationalError("disk I/O error")

    monkeypatch.setattr(servicio, "_movement", falla)
    r = reserve(client, "ord-1", 1050.00)
    assert r.status_code == 503 and r.json()["code"] == "SERVICE_UNAVAILABLE"

    monkeypatch.undo()
    w = wallet(client)
    assert (w["available"], w["reserved"]) == (100000.0, 0.0)
    assert client.get("/internal/v1/wallet/reservations/ord-1", headers=ORDER).status_code == 404

    # Al recuperarse, Order puede reintentar con el mismo orderId y ahora sí se registra.
    assert reserve(client, "ord-1", 1050.00).status_code == 201


def test_validaciones_responden_400_con_los_campos(client):
    casos = [
        {"estimatedAmount": -5},
        {"estimatedAmount": 10.001},
        {"symbol": "aapl"},
        {"quantity": 0},
        {"userId": "no-es-uuid"},
    ]
    base = {"orderId": "v", "userId": "11111111-1111-4111-8111-111111111111", "symbol": "AAPL",
            "quantity": 1, "estimatedAmount": 10}
    for cambio in casos:
        r = client.post("/internal/v1/wallet/reservations", headers=ORDER, json={**base, **cambio})
        assert r.status_code == 400, cambio
        cuerpo = r.json()
        assert cuerpo["code"] == "VALIDATION_ERROR" and cuerpo["errors"], cambio
    assert wallet(client)["reserved"] == 0.0


def test_reserva_inexistente_y_ruta_inexistente(client):
    r = client.post("/internal/v1/wallet/reservations/nada/release", headers=ORDER)
    assert r.status_code == 404 and r.json()["code"] == "RESERVATION_NOT_FOUND"
    r = client.get("/api/v1/wallet/no-existe", headers=ORDER)
    assert r.status_code == 404 and r.json()["code"] == "NOT_FOUND"


def test_health(client):
    assert client.get("/actuator/health").json() == {"status": "UP"}
