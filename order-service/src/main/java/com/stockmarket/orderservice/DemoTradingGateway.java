package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistent synthetic Wallet + Portfolio, strictly local/test. All methods participate in the
 * caller's JDBC transaction; no remote financial services.
 */
@Component
@Profile({"local", "test"})
public class DemoTradingGateway implements TradingGateway, ApplicationRunner {
  public static final UUID ANA = UUID.fromString("11111111-1111-4111-8111-111111111111");
  public static final UUID BRUNO = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private final JdbcTemplate db;

  public DemoTradingGateway(JdbcTemplate db) {
    this.db = db;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments ignored) {
    seed();
  }

  public void seed() {
    db.queryForObject("SELECT id FROM engine_lock WHERE id=1 FOR UPDATE", Integer.class);
    for (UUID user : List.of(ANA, BRUNO)) {
      if (db.queryForObject(
              "SELECT COUNT(*) FROM demo_wallets WHERE user_id=?", Integer.class, user)
          == 0) {
        db.update("INSERT INTO demo_wallets(user_id,available,reserved) VALUES (?,10000,0)", user);
        for (String symbol : List.of("AAPL", "MSFT", "NVDA"))
          db.update(
              "INSERT INTO demo_positions(user_id,symbol,quantity,reserved) VALUES (?,?,10,0)",
              user,
              symbol);
      }
    }
  }

  @Override
  public void reserve(Order order) {
    int updated;
    if (order.side() == Side.BUY)
      updated =
          db.update(
              "UPDATE demo_wallets SET available=available-?,reserved=reserved+? WHERE user_id=?"
                  + " AND available>=?",
              order.reservedAmount(),
              order.reservedAmount(),
              order.userId(),
              order.reservedAmount());
    else
      updated =
          db.update(
              "UPDATE demo_positions SET reserved=reserved+? WHERE user_id=? AND symbol=? AND"
                  + " quantity-reserved>=?",
              order.quantity(),
              order.userId(),
              order.symbol(),
              order.quantity());
    if (updated != 1)
      throw ApiException.conflict(
          order.side() == Side.BUY ? "INSUFFICIENT_FUNDS" : "INSUFFICIENT_POSITION",
          "Saldo o posición disponible insuficiente en el simulador.");
    movement(order, "RESERVE", order.reservedAmount());
  }

  @Override
  public void release(Order order) {
    int updated;
    if (order.side() == Side.BUY)
      updated =
          db.update(
              "UPDATE demo_wallets SET available=available+?,reserved=reserved-? WHERE user_id=?"
                  + " AND reserved>=?",
              order.reservedAmount(),
              order.reservedAmount(),
              order.userId(),
              order.reservedAmount());
    else
      updated =
          db.update(
              "UPDATE demo_positions SET reserved=reserved-? WHERE user_id=? AND symbol=? AND"
                  + " reserved>=?",
              order.quantity(),
              order.userId(),
              order.symbol(),
              order.quantity());
    if (updated != 1)
      throw ApiException.conflict("RESERVATION_MISMATCH", "No se encontró la reserva esperada.");
    movement(order, "RELEASE", order.reservedAmount());
  }

  @Override
  public void settle(Order order, BigDecimal price) {
    BigDecimal amount = price.multiply(BigDecimal.valueOf(order.quantity()));
    int updated;
    if (order.side() == Side.BUY) {
      if (amount.compareTo(order.reservedAmount()) > 0)
        throw ApiException.conflict("RESERVATION_EXCEEDED", "La ejecución excede la reserva.");
      updated =
          db.update(
              "UPDATE demo_wallets SET reserved=reserved-?,available=available+? WHERE user_id=?"
                  + " AND reserved>=?",
              order.reservedAmount(),
              order.reservedAmount().subtract(amount),
              order.userId(),
              order.reservedAmount());
      int positions =
          db.update(
              "UPDATE demo_positions SET quantity=quantity+? WHERE user_id=? AND symbol=?",
              order.quantity(),
              order.userId(),
              order.symbol());
      if (positions == 0)
        db.update(
            "INSERT INTO demo_positions(user_id,symbol,quantity,reserved) VALUES (?,?,?,0)",
            order.userId(),
            order.symbol(),
            order.quantity());
    } else {
      updated =
          db.update(
              "UPDATE demo_positions SET quantity=quantity-?,reserved=reserved-? WHERE user_id=?"
                  + " AND symbol=? AND reserved>=? AND quantity>=?",
              order.quantity(),
              order.quantity(),
              order.userId(),
              order.symbol(),
              order.quantity(),
              order.quantity());
      int wallet =
          db.update(
              "UPDATE demo_wallets SET available=available+? WHERE user_id=?",
              amount,
              order.userId());
      if (wallet != 1)
        throw ApiException.conflict("WALLET_NOT_FOUND", "No existe la cartera simulada.");
    }
    if (updated != 1)
      throw ApiException.conflict("RESERVATION_MISMATCH", "No se encontró la reserva esperada.");
    movement(order, "SETTLE", amount);
  }

  private void movement(Order order, String operation, BigDecimal amount) {
    db.update(
        "INSERT INTO demo_movements(order_id,operation,amount) VALUES (?,?,?)",
        order.id(),
        operation,
        amount);
  }

  @Transactional(readOnly = true)
  public Map<String, Object> wallet(UUID user) {
    var results =
        db.query(
            "SELECT available,reserved FROM demo_wallets WHERE user_id=?",
            (rs, n) -> {
              Map<String, Object> result = new LinkedHashMap<>();
              result.put("available", rs.getBigDecimal("available"));
              result.put("reserved", rs.getBigDecimal("reserved"));
              result.put("simulated", true);
              return result;
            },
            user);
    if (results.isEmpty())
      throw new ApiException(
          org.springframework.http.HttpStatus.NOT_FOUND,
          "WALLET_NOT_FOUND",
          "No existe la cartera simulada.");
    return results.getFirst();
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> portfolio(UUID user) {
    return db.query(
        "SELECT symbol,quantity,reserved FROM demo_positions WHERE user_id=? ORDER BY symbol",
        (rs, n) ->
            Map.<String, Object>of(
                "symbol",
                rs.getString("symbol"),
                "quantity",
                rs.getInt("quantity"),
                "reserved",
                rs.getInt("reserved"),
                "simulated",
                true),
        user);
  }
}
