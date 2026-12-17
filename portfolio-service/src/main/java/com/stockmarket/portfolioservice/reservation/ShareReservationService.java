package com.stockmarket.portfolioservice.reservation;

import com.stockmarket.portfolioservice.error.PortfolioException;
import com.stockmarket.portfolioservice.portfolio.Position;
import com.stockmarket.portfolioservice.portfolio.PositionId;
import com.stockmarket.portfolioservice.portfolio.PositionRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reservas de acciones para órdenes de venta pendientes (contrato Order → Portfolio).
 *
 * <p>Máquina de estados por orden: {@code ACTIVE → RELEASED} (orden cancelada) o {@code ACTIVE → SETTLED} (venta
 * ejecutada, ver {@code ExecutionService}). Es imposible vender dos veces los mismos títulos o devolver los de una
 * venta ya ejecutada, aunque Order reintente o los avisos lleguen en desorden.
 *
 * <p>Orden de bloqueo, igual en todas las operaciones: primero la fila de la posición ({@code FOR UPDATE}) y después
 * la de la reserva. Así una reserva, una liberación y una ejecución concurrentes nunca se interbloquean.
 */
@Service
public class ShareReservationService {

    public enum Status { ACTIVE, RELEASED, SETTLED }

    public record Reservation(String orderId, UUID userId, String symbol, long quantity, Status status) {
    }

    /** {@code replayed}: la reserva ya existía (reintento); no se modificó nada. */
    public record Result(Reservation reservation, long availableQuantity, long reservedQuantity, boolean replayed) {
    }

    private static final Logger log = LoggerFactory.getLogger(ShareReservationService.class);

    private final JdbcTemplate jdbc;
    private final PositionRepository positions;

    public ShareReservationService(JdbcTemplate jdbc, PositionRepository positions) {
        this.jdbc = jdbc;
        this.positions = positions;
    }

    @Transactional
    public Result reserve(String orderId, UUID userId, String rawSymbol, long quantity) {
        String symbol = rawSymbol.trim().toUpperCase(Locale.ROOT);
        Position position = positions.findForUpdate(userId, symbol).orElse(null);

        Optional<Reservation> previous = findForUpdate(orderId);
        if (previous.isPresent()) {
            Reservation r = previous.get();
            if (!r.userId().equals(userId) || !r.symbol().equals(symbol) || r.quantity() != quantity) {
                throw new PortfolioException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                        "Ya existe una reserva para la orden " + orderId + " con otros datos");
            }
            log.info("Reserva {} repetida: se devuelve la original", orderId);
            return result(r, position, true);
        }
        Integer executed = jdbc.queryForObject(
                "SELECT count(*) FROM processed_executions WHERE order_id = ?", Integer.class, orderId);
        if (executed != null && executed > 0) {
            throw new PortfolioException(HttpStatus.CONFLICT, "ORDER_ALREADY_EXECUTED",
                    "La orden " + orderId + " ya se ejecutó; no se pueden reservar títulos");
        }
        long available = position == null ? 0 : position.availableQuantity();
        if (position == null || !position.reserve(quantity)) {
            throw PortfolioException.insufficientPosition(symbol, available, quantity);
        }
        try {
            jdbc.update("""
                    INSERT INTO share_reservations (order_id, user_id, symbol, quantity, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')""", orderId, userId, symbol, quantity);
        } catch (DuplicateKeyException e) {
            // La misma orden se reservó a la vez para OTRO símbolo: no es un reintento.
            throw new PortfolioException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                    "Ya existe una reserva para la orden " + orderId + " con otros datos");
        }
        log.info("Reserva {}: {} títulos de {} apartados para userId={} (disponibles {} → {})", orderId, quantity,
                symbol, userId, available, position.availableQuantity());
        return result(new Reservation(orderId, userId, symbol, quantity, Status.ACTIVE), position, false);
    }

    @Transactional
    public Result release(String orderId) {
        Reservation seen = find(orderId).orElseThrow(() -> notFound(orderId));
        Position position = positions.findForUpdate(seen.userId(), seen.symbol()).orElseThrow();
        Reservation r = findForUpdate(orderId).orElseThrow();
        switch (r.status()) {
            case RELEASED -> {
                return result(r, position, true);
            }
            case SETTLED -> throw new PortfolioException(HttpStatus.CONFLICT, "RESERVATION_NOT_ACTIVE",
                    "La venta " + orderId + " ya se ejecutó; sus títulos no se pueden liberar");
            default -> {
                position.releaseReserved(r.quantity());
                jdbc.update("UPDATE share_reservations SET status = 'RELEASED', updated_at = now() WHERE order_id = ?",
                        orderId);
                log.info("Reserva {} liberada: {} títulos de {} vuelven a estar disponibles", orderId, r.quantity(),
                        r.symbol());
                return result(new Reservation(orderId, r.userId(), r.symbol(), r.quantity(), Status.RELEASED),
                        position, false);
            }
        }
    }

    @Transactional(readOnly = true)
    public Result get(String orderId) {
        Reservation r = find(orderId).orElseThrow(() -> notFound(orderId));
        return result(r, positions.findById(new PositionId(r.userId(), r.symbol())).orElse(null), false);
    }

    /** Para {@code ExecutionService}: la reserva ACTIVA de una venta, bloqueada (la posición ya debe estarlo). */
    public Optional<Reservation> findForUpdate(String orderId) {
        return first(jdbc.query("SELECT * FROM share_reservations WHERE order_id = ? FOR UPDATE", this::row,
                orderId));
    }

    /** Para {@code ExecutionService}: marca la reserva como liquidada en la misma transacción que la venta. */
    public void markSettled(String orderId) {
        jdbc.update("UPDATE share_reservations SET status = 'SETTLED', updated_at = now() WHERE order_id = ?", orderId);
    }

    private Optional<Reservation> find(String orderId) {
        return first(jdbc.query("SELECT * FROM share_reservations WHERE order_id = ?", this::row, orderId));
    }

    private static Optional<Reservation> first(List<Reservation> rows) {
        return rows.stream().findFirst();
    }

    private Reservation row(ResultSet rs, int ignored) throws SQLException {
        return new Reservation(rs.getString("order_id"), rs.getObject("user_id", UUID.class),
                rs.getString("symbol"), rs.getLong("quantity"), Status.valueOf(rs.getString("status")));
    }

    private static Result result(Reservation r, Position p, boolean replayed) {
        return new Result(r, p == null ? 0 : p.availableQuantity(), p == null ? 0 : p.getReservedQuantity(),
                replayed);
    }

    private static PortfolioException notFound(String orderId) {
        return new PortfolioException(HttpStatus.NOT_FOUND, "RESERVATION_NOT_FOUND",
                "No existe una reserva de títulos para la orden " + orderId);
    }
}
