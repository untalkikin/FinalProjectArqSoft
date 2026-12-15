package com.stockmarket.analyticsservice.analytics;

import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Operaciones ejecutadas recibidas por eventos (segunda fuente del MapReduce, junto al CSV). */
@Repository
public class TradeEventRepository {

    private final JdbcTemplate jdbc;

    public TradeEventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Guarda la operación. Devuelve {@code false} si esa orden ya estaba registrada (con otro eventId). */
    public boolean insertIfOrderAbsent(String eventId, TradeRecord trade) {
        int rows = jdbc.update("""
                INSERT INTO trade_events (event_id, order_id, user_id, symbol, side, quantity, execution_price,
                                          executed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (order_id) DO NOTHING
                """, eventId, trade.orderId(), UUID.fromString(trade.userId()), trade.symbol(), trade.side().name(),
                trade.quantity(), trade.executionPrice(), Timestamp.from(trade.executedAt()));
        return rows == 1;
    }

    /** Operaciones con {@code from <= executed_at < to}. */
    public List<TradeRecord> findExecutedBetween(Instant from, Instant to) {
        return jdbc.query("""
                SELECT order_id, user_id, symbol, side, quantity, execution_price, executed_at
                FROM trade_events
                WHERE executed_at >= ? AND executed_at < ?
                ORDER BY executed_at
                """, (rs, n) -> new TradeRecord(
                        rs.getString("order_id"),
                        rs.getString("user_id"),
                        rs.getString("symbol"),
                        TradeSide.valueOf(rs.getString("side")),
                        rs.getLong("quantity"),
                        rs.getBigDecimal("execution_price"),
                        TradeRecord.STATUS_EXECUTED,
                        rs.getTimestamp("executed_at").toInstant(),
                        TradeRecord.Source.LIVE_EVENT),
                Timestamp.from(from), Timestamp.from(to));
    }
}
