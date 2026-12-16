"""El adaptador del contrato Order → Wallet: Order envía la orden con su estado y Wallet decide qué hacer."""

from tests.conftest import ANA_ID, EVENTS, ORDER, movements, wallet


def update(client, status, side="BUY", order_id="ord-1", quantity=10, **extra):
    body = {"orderId": order_id, "userId": ANA_ID, "side": side, "symbol": "AAPL",
            "quantity": quantity, "status": status, **extra}
    return client.post("/internal/v1/wallet/order-updates", headers=ORDER, json=body)


def test_compra_pendiente_reserva_y_cancelada_libera(client):
    r = update(client, "PENDING", estimatedAmount=1050.00)
    assert r.status_code == 201 and r.json()["action"] == "RESERVE"
    r = update(client, "CANCELLED", estimatedAmount=1050.00)
    assert r.status_code == 200 and r.json()["action"] == "RELEASE"
    assert wallet(client)["available"] == 100000.0


def test_compra_pendiente_y_ejecutada_liquida(client):
    update(client, "PENDING", estimatedAmount=1050.00)
    r = update(client, "EXECUTED", estimatedAmount=1050.00, executionPrice=104.00)
    assert r.json()["action"] == "SETTLE"
    assert wallet(client)["available"] == 98960.0


def test_evento_duplicado_no_aplica_dos_veces(client):
    """Escenario: evento duplicado → el movimiento no se aplica dos veces."""
    for _ in range(3):
        update(client, "PENDING", estimatedAmount=1050.00)
    for _ in range(3):
        update(client, "EXECUTED", estimatedAmount=1050.00, executionPrice=104.00)
    tipos = [m["type"] for m in movements(client)]
    assert (tipos.count("RESERVE"), tipos.count("DEBIT")) == (1, 1)
    assert wallet(client)["available"] == 98960.0


def test_orden_de_mercado_ejecutada_cobra_directo(client):
    r = update(client, "EXECUTED", order_id="mkt-1", quantity=2, executionPrice=100.50)
    assert r.status_code == 201 and r.json()["action"] == "DEBIT"
    assert wallet(client)["available"] == 99799.0


def test_venta_ejecutada_abona_y_venta_pendiente_no_toca_el_saldo(client):
    r = update(client, "PENDING", side="SELL", order_id="sell-1", quantity=4)
    assert r.json()["action"] == "NONE"
    r = update(client, "EXECUTED", side="SELL", order_id="sell-1", quantity=4, executionPrice=230.00)
    assert r.json()["action"] == "CREDIT"
    assert wallet(client)["available"] == 100920.0


def test_compra_rechazada_sin_reserva_no_hace_nada(client):
    r = update(client, "REJECTED", order_id="ord-z")
    assert r.status_code == 200 and r.json()["action"] == "NONE"


def test_campos_obligatorios_segun_el_estado(client):
    assert update(client, "PENDING").json()["code"] == "VALIDATION_ERROR"
    assert update(client, "EXECUTED", order_id="o2").json()["code"] == "VALIDATION_ERROR"


def test_reservar_una_orden_ya_cobrada_como_mercado_es_conflicto(client):
    update(client, "EXECUTED", order_id="o3", quantity=1, executionPrice=100)
    r = update(client, "PENDING", order_id="o3", quantity=1, estimatedAmount=100)
    assert r.status_code == 409 and r.json()["code"] == "ORDER_ALREADY_EXECUTED"


def test_feed_de_eventos_con_sequence_y_event_id(client):
    update(client, "PENDING", estimatedAmount=1050.00)
    update(client, "EXECUTED", estimatedAmount=1050.00, executionPrice=104.00)

    feed = client.get("/internal/v1/wallet/events?after=0", headers=EVENTS).json()
    tipos = [e["eventType"] for e in feed["events"]]
    assert tipos[-2:] == ["FUNDS_RESERVED", "FUNDS_SETTLED"]
    assert len({e["eventId"] for e in feed["events"]}) == len(feed["events"])
    assert feed["nextAfter"] == feed["events"][-1]["sequence"]

    liquidado = feed["events"][-1]["data"]
    assert (liquidado["amount"], liquidado["released"], liquidado["executionPrice"]) == (1040.0, 10.0, 104.0)

    siguiente = client.get(f"/internal/v1/wallet/events?after={feed['nextAfter']}", headers=EVENTS).json()
    assert siguiente == {"events": [], "nextAfter": feed["nextAfter"]}

    solo = client.get("/internal/v1/wallet/events?type=FUNDS_SETTLED", headers=EVENTS).json()
    assert [e["eventType"] for e in solo["events"]] == ["FUNDS_SETTLED"]
