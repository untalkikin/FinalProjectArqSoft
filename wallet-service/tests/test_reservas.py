"""Ciclo de la reserva y escenarios obligatorios del PDF (§5) que tocan a Wallet."""

from tests.conftest import ANA, BRUNO_ID, ORDER, movements, reserve, wallet


def test_saldo_inicial_distingue_disponible_y_reservado(client):
    w = wallet(client)
    assert (w["available"], w["reserved"], w["total"]) == (100000.0, 0.0, 100000.0)


def test_reservar_aparta_fondos_y_registra_movimiento(client):
    r = reserve(client, "ord-1", 1050.00)
    assert r.status_code == 201
    assert r.json()["reservation"]["status"] == "ACTIVE"

    w = wallet(client)
    assert (w["available"], w["reserved"], w["total"]) == (98950.0, 1050.0, 100000.0)
    assert movements(client)[0]["type"] == "RESERVE"


def test_orden_limitada_no_ejecutada_no_registra_cobro(client):
    """Escenario: orden limitada no ejecutada → permanece PENDING y no hay compra definitiva."""
    reserve(client, "ord-1", 1050.00)
    tipos = {m["type"] for m in movements(client)}
    assert "DEBIT" not in tipos
    assert client.get("/internal/v1/wallet/reservations/ord-1", headers=ORDER).json()["reservation"]["status"] == "ACTIVE"


def test_cancelar_libera_la_reserva_y_restaura_el_disponible(client):
    """Escenario: cancelación de orden con reserva → los fondos se liberan."""
    reserve(client, "ord-1", 1050.00)
    r = client.post("/internal/v1/wallet/reservations/ord-1/release", headers=ORDER)
    assert r.status_code == 200
    assert r.json()["reservation"]["status"] == "RELEASED"

    w = wallet(client)
    assert (w["available"], w["reserved"]) == (100000.0, 0.0)


def test_liberar_dos_veces_no_duplica_el_movimiento(client):
    reserve(client, "ord-1", 1050.00)
    client.post("/internal/v1/wallet/reservations/ord-1/release", headers=ORDER)
    r = client.post("/internal/v1/wallet/reservations/ord-1/release", headers=ORDER)
    assert r.status_code == 200
    assert r.headers["Idempotent-Replayed"] == "true"
    assert [m["type"] for m in movements(client)].count("RELEASE") == 1
    assert wallet(client)["available"] == 100000.0


def test_ejecutar_cobra_el_precio_real_y_libera_el_sobrante(client):
    """Escenario: el precio alcanza el límite → se cobra una sola vez.

    Se reservaron 10 × $105 = $1,050, pero la orden se ejecutó a $104: se cobran $1,040 y regresan $10.
    """
    reserve(client, "ord-1", 1050.00)
    r = client.post("/internal/v1/wallet/reservations/ord-1/settle", headers=ORDER, json={"executionPrice": 104.00})
    assert r.status_code == 200
    cuerpo = r.json()
    assert cuerpo["reservation"]["status"] == "SETTLED"
    assert cuerpo["reservation"]["settledAmount"] == 1040.0

    w = wallet(client)
    assert (w["available"], w["reserved"], w["total"]) == (98960.0, 0.0, 98960.0)
    ultimos = [(m["type"], m["amount"]) for m in movements(client)[:2]]
    assert ultimos == [("RELEASE", 10.0), ("DEBIT", 1040.0)]


def test_ejecutar_al_precio_limite_no_genera_sobrante(client):
    reserve(client, "ord-1", 1050.00)
    client.post("/internal/v1/wallet/reservations/ord-1/settle", headers=ORDER, json={"executionPrice": 105.00})
    assert wallet(client)["available"] == 98950.0
    assert [m["type"] for m in movements(client)].count("RELEASE") == 0


def test_ejecucion_repetida_se_aplica_una_sola_vez(client):
    reserve(client, "ord-1", 1050.00)
    for _ in range(3):
        r = client.post("/internal/v1/wallet/reservations/ord-1/settle", headers=ORDER,
                        json={"executionPrice": 104.00})
        assert r.status_code == 200
    assert wallet(client)["available"] == 98960.0
    assert [m["type"] for m in movements(client)].count("DEBIT") == 1


def test_no_se_puede_cobrar_una_reserva_liberada_ni_liberar_una_cobrada(client):
    reserve(client, "ord-a", 1000.00)
    client.post("/internal/v1/wallet/reservations/ord-a/release", headers=ORDER)
    r = client.post("/internal/v1/wallet/reservations/ord-a/settle", headers=ORDER, json={"executionPrice": 100})
    assert r.status_code == 409 and r.json()["code"] == "RESERVATION_NOT_ACTIVE"

    reserve(client, "ord-b", 1000.00)
    client.post("/internal/v1/wallet/reservations/ord-b/settle", headers=ORDER, json={"executionPrice": 100})
    r = client.post("/internal/v1/wallet/reservations/ord-b/release", headers=ORDER)
    assert r.status_code == 409 and r.json()["code"] == "RESERVATION_NOT_ACTIVE"
    assert wallet(client)["available"] == 99000.0


def test_cobro_mayor_a_lo_reservado_se_rechaza_sin_cambios(client):
    reserve(client, "ord-1", 1050.00)
    r = client.post("/internal/v1/wallet/reservations/ord-1/settle", headers=ORDER, json={"executionPrice": 106.00})
    assert r.status_code == 409 and r.json()["code"] == "SETTLEMENT_EXCEEDS_RESERVATION"
    w = wallet(client)
    assert (w["available"], w["reserved"]) == (98950.0, 1050.0)


def test_liquidar_con_otra_cantidad_se_rechaza(client):
    reserve(client, "ord-1", 1050.00)
    r = client.post("/internal/v1/wallet/reservations/ord-1/settle", headers=ORDER,
                    json={"executionPrice": 104.00, "quantity": 7})
    assert r.status_code == 400 and r.json()["code"] == "QUANTITY_MISMATCH"


def test_saldo_insuficiente_rechaza_sin_dejar_saldo_negativo(client):
    """Escenario: saldo insuficiente → la orden se rechaza sin saldos negativos."""
    r = reserve(client, "ord-cara", 100000.01)
    assert r.status_code == 409
    assert r.headers["content-type"].startswith("application/problem+json")
    cuerpo = r.json()
    assert cuerpo["code"] == "INSUFFICIENT_FUNDS"
    assert (cuerpo["available"], cuerpo["required"]) == (100000.0, 100000.01)

    w = wallet(client)
    assert (w["available"], w["reserved"]) == (100000.0, 0.0)
    r = client.get("/internal/v1/wallet/reservations/ord-cara", headers=ORDER)
    assert r.status_code == 404


def test_se_puede_reservar_exactamente_todo_el_disponible(client):
    assert reserve(client, "ord-todo", 100000.00).status_code == 201
    assert wallet(client)["available"] == 0.0
    assert reserve(client, "ord-otra", 0.01).json()["code"] == "INSUFFICIENT_FUNDS"


def test_reserva_repetida_no_duplica_y_con_otros_datos_es_conflicto(client):
    """Escenario: solicitud repetida → no se duplica el movimiento."""
    assert reserve(client, "ord-1", 1050.00).status_code == 201
    r = reserve(client, "ord-1", 1050.00)
    assert r.status_code == 200 and r.headers["Idempotent-Replayed"] == "true"
    assert wallet(client)["reserved"] == 1050.0
    assert [m["type"] for m in movements(client)].count("RESERVE") == 1

    r = reserve(client, "ord-1", 2000.00)
    assert r.status_code == 409 and r.json()["code"] == "IDEMPOTENCY_CONFLICT"


def test_usuario_sin_cartera_recibe_404(client):
    r = reserve(client, "ord-x", 10.0, user_id="99999999-9999-4999-8999-999999999999")
    assert r.status_code == 404 and r.json()["code"] == "WALLET_NOT_FOUND"


def test_abrir_cartera_es_idempotente(client):
    uid = "44444444-4444-4444-8444-444444444444"
    r1 = client.put(f"/internal/v1/wallet/accounts/{uid}", headers=ORDER)
    r2 = client.put(f"/internal/v1/wallet/accounts/{uid}", headers=ORDER, json={"initialBalance": 5})
    assert (r1.status_code, r2.status_code) == (201, 200)
    assert r2.json()["available"] == 100000.0


def test_cada_usuario_tiene_su_propia_cartera(client):
    reserve(client, "ord-b", 500.00, user_id=BRUNO_ID)
    assert wallet(client, ANA)["available"] == 100000.0


def test_cargo_y_abono_directos_son_idempotentes(client):
    cargo = {"orderId": "mkt-1", "userId": "11111111-1111-4111-8111-111111111111", "amount": 200.00}
    assert client.post("/internal/v1/wallet/debits", headers=ORDER, json=cargo).status_code == 201
    assert client.post("/internal/v1/wallet/debits", headers=ORDER, json=cargo).status_code == 200
    abono = {**cargo, "orderId": "sell-1", "amount": 50.00}
    assert client.post("/internal/v1/wallet/credits", headers=ORDER, json=abono).status_code == 201
    assert client.post("/internal/v1/wallet/credits", headers=ORDER, json=abono).status_code == 200
    assert wallet(client)["available"] == 99850.0

    otro = client.post("/internal/v1/wallet/debits", headers=ORDER, json={**cargo, "amount": 999})
    assert otro.status_code == 409 and otro.json()["code"] == "IDEMPOTENCY_CONFLICT"


def test_cargo_directo_no_puede_saltarse_una_reserva(client):
    reserve(client, "ord-1", 1050.00)
    r = client.post("/internal/v1/wallet/debits", headers=ORDER,
                    json={"orderId": "ord-1", "userId": "11111111-1111-4111-8111-111111111111", "amount": 1050})
    assert r.status_code == 409 and r.json()["code"] == "RESERVATION_EXISTS"
