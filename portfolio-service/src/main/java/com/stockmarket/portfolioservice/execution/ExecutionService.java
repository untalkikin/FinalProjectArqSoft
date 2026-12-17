package com.stockmarket.portfolioservice.execution;

import com.stockmarket.portfolioservice.error.PortfolioException;
import com.stockmarket.portfolioservice.portfolio.PortfolioCalculator;
import com.stockmarket.portfolioservice.portfolio.Position;
import com.stockmarket.portfolioservice.portfolio.PositionId;
import com.stockmarket.portfolioservice.portfolio.PositionRepository;
import com.stockmarket.portfolioservice.reservation.ShareReservationService;
import com.stockmarket.portfolioservice.reservation.ShareReservationService.Reservation;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aplica al portafolio las órdenes ejecutadas que informa Order (contrato Order → Portfolio).
 *
 * <p>Todo ocurre en <b>una sola transacción</b>:
 * <ol>
 *   <li>{@code INSERT INTO processed_executions ... ON CONFLICT (order_id) DO NOTHING}. Si no inserta nada, el
 *       {@code orderId} ya se aplicó: se responde con el estado actual y <b>no se modifica nada</b> (escenario
 *       "Evento duplicado"). Si llegan dos copias a la vez, PostgreSQL hace esperar a la segunda hasta que la primera
 *       confirma, y entonces la segunda ve el conflicto.</li>
 *   <li>Se bloquea la fila de la posición ({@code SELECT ... FOR UPDATE}) y se aplica la compra o la venta.</li>
 *   <li>Venta con reserva (Order apartó los títulos al crear la orden): consume la reserva y la marca SETTLED.
 *       Venta sin reserva: solo puede usar títulos libres (los apartados para otras órdenes no se tocan).</li>
 *   <li>Si la venta supera la tenencia se lanza {@code INSUFFICIENT_POSITION}: la transacción se revierte completa,
 *       incluido el registro del {@code orderId} (no queda una operación a medias).</li>
 * </ol>
 */
@Service
public class ExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ExecutionService.class);

    private final JdbcTemplate jdbc;
    private final PositionRepository positions;
    private final ShareReservationService reservations;

    public ExecutionService(JdbcTemplate jdbc, PositionRepository positions, ShareReservationService reservations) {
        this.jdbc = jdbc;
        this.positions = positions;
        this.reservations = reservations;
    }

    public record Result(ExecutionResponse response, boolean applied) {
    }

    @Transactional
    public Result register(ExecutionRequest request) {
        String symbol = request.symbol().trim().toUpperCase(Locale.ROOT);
        UUID userId = request.userId();
        long quantity = request.quantity();
        BigDecimal price = request.executionPrice();

        int inserted = jdbc.update("""
                INSERT INTO processed_executions (order_id, user_id, side, symbol, quantity, execution_price)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (order_id) DO NOTHING""",
                request.orderId(), userId, request.side().name(), symbol, quantity, price);

        if (inserted == 0) {
            requireSameExecution(request.orderId(), userId, request.side(), symbol, quantity, price);
            log.info("Ejecución {} repetida: se ignora (no se aplica dos veces)", request.orderId());
            Position current = positions.findById(new PositionId(userId, symbol)).orElse(null);
            return new Result(response(request, symbol, false, current), false);
        }

        Position position;
        if (request.side() == Side.BUY) {
            // Garantiza que la fila existe antes de bloquearla (dos primeras compras simultáneas no chocan).
            jdbc.update("""
                    INSERT INTO positions (user_id, symbol, quantity, average_price) VALUES (?, ?, 0, 0)
                    ON CONFLICT (user_id, symbol) DO NOTHING""", userId, symbol);
            position = positions.findForUpdate(userId, symbol).orElseThrow();
            position.applyBuy(quantity, price);
        } else {
            position = positions.findForUpdate(userId, symbol).orElse(null);
            Optional<Reservation> reservation = reservations.findForUpdate(request.orderId());
            if (reservation.isPresent()) {
                // Venta con títulos apartados por Order al crear la orden: se consumen esos títulos.
                Reservation r = reservation.get();
                if (r.status() != ShareReservationService.Status.ACTIVE) {
                    throw new PortfolioException(HttpStatus.CONFLICT, "RESERVATION_NOT_ACTIVE",
                            "La reserva de la orden " + request.orderId() + " está " + r.status()
                                    + "; no se puede ejecutar la venta");
                }
                if (!r.userId().equals(userId) || !r.symbol().equals(symbol) || r.quantity() != quantity) {
                    throw PortfolioException.orderIdConflict(request.orderId());
                }
                position.applyReservedSell(quantity);
                reservations.markSettled(request.orderId());
            } else {
                long available = position == null ? 0 : position.availableQuantity();
                if (position == null || !position.applySell(quantity)) {
                    throw PortfolioException.insufficientPosition(symbol, available, quantity);
                }
            }
        }
        log.info("Ejecución {} aplicada: {} {} {} @ {} → tenencia {} @ promedio {}", request.orderId(),
                request.side(), quantity, symbol, price, position.getQuantity(), position.getAveragePrice());
        return new Result(response(request, symbol, true, position), true);
    }

    /** Un reintento debe traer exactamente los mismos datos; si no, es otro hecho con un id repetido. */
    private void requireSameExecution(String orderId, UUID userId, Side side, String symbol, long quantity,
                                      BigDecimal price) {
        Map<String, Object> previous = jdbc.queryForMap(
                "SELECT user_id, side, symbol, quantity, execution_price FROM processed_executions WHERE order_id = ?",
                orderId);
        boolean same = userId.equals(previous.get("user_id"))
                && side.name().equals(previous.get("side"))
                && symbol.equals(previous.get("symbol"))
                && quantity == ((Number) previous.get("quantity")).longValue()
                && price.compareTo((BigDecimal) previous.get("execution_price")) == 0;
        if (!same) {
            throw PortfolioException.orderIdConflict(orderId);
        }
    }

    private static ExecutionResponse response(ExecutionRequest r, String symbol, boolean applied, Position p) {
        ExecutionResponse.PositionState state = p == null
                ? new ExecutionResponse.PositionState(symbol, 0,
                        BigDecimal.ZERO.setScale(PortfolioCalculator.AVERAGE_PRICE_SCALE))
                : new ExecutionResponse.PositionState(symbol, p.getQuantity(), p.getAveragePrice());
        return new ExecutionResponse(r.orderId(), r.userId(), r.side(), symbol, r.quantity(), r.executionPrice(),
                applied, state);
    }
}
