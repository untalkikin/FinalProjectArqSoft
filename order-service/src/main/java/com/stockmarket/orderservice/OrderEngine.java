package com.stockmarket.orderservice;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.orderservice.Models.*;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderEngine {
  private final JdbcTemplate db;
  private final TradingGateway trading;
  private final ObjectMapper mapper;
  private final Clock clock;
  private final long maxAge;
  private final long maxFuture;

  public OrderEngine(
      JdbcTemplate db,
      TradingGateway trading,
      ObjectMapper mapper,
      Clock clock,
      @Value("${app.quotes.max-age-seconds:300}") long maxAge,
      @Value("${app.quotes.max-future-seconds:30}") long maxFuture) {
    this.db = db;
    this.trading = trading;
    this.mapper = mapper;
    this.clock = clock;
    if (maxAge < 1 || maxFuture < 0)
      throw new IllegalArgumentException("Invalid quote time limits");
    this.maxAge = maxAge;
    this.maxFuture = maxFuture;
  }

  // Deliberate academic trade-off: serialize engine writes across all instances.
  // Unlike synchronized, this lock also covers multiple processes and transaction rollback.
  private void lock() {
    db.queryForObject("SELECT id FROM engine_lock WHERE id=1 FOR UPDATE", Integer.class);
  }

  static OffsetDateTime sqlTime(Instant value) {
    return value.atOffset(ZoneOffset.UTC);
  }

  static Instant instant(ResultSet rs, String name) throws SQLException {
    return rs.getObject(name, OffsetDateTime.class).toInstant();
  }

  static Order row(ResultSet rs, int ignored) throws SQLException {
    return new Order(
        rs.getObject("id", UUID.class),
        rs.getObject("user_id", UUID.class),
        Side.valueOf(rs.getString("side")),
        OrderType.valueOf(rs.getString("order_type")),
        rs.getString("symbol"),
        rs.getInt("quantity"),
        rs.getBigDecimal("limit_price"),
        rs.getBigDecimal("reserved_amount"),
        Status.valueOf(rs.getString("status")),
        rs.getBigDecimal("execution_price"),
        instant(rs, "created_at"),
        instant(rs, "updated_at"));
  }

  static boolean samePrice(BigDecimal left, BigDecimal right) {
    return left == null ? right == null : right != null && left.compareTo(right) == 0;
  }

  static boolean matches(Order order, BigDecimal price) {
    return order.type() == OrderType.MARKET
        || (order.side() == Side.BUY
            ? price.compareTo(order.limitPrice()) <= 0
            : price.compareTo(order.limitPrice()) >= 0);
  }

  @Transactional
  public Created create(UUID userId, String key, CreateOrder body) {
    if (key == null || !key.matches("[A-Za-z0-9_-]{1,128}"))
      throw new ApiException(
          HttpStatus.BAD_REQUEST,
          "IDEMPOTENCY_KEY_REQUIRED",
          "Envía Idempotency-Key (1–128 letras, números, guion o guion bajo).");
    if ((body.type() == OrderType.LIMIT) != (body.limitPrice() != null))
      throw new ApiException(
          HttpStatus.BAD_REQUEST,
          "INVALID_LIMIT_PRICE",
          "LIMIT requiere limitPrice; MARKET no lo admite.");
    String symbol = body.symbol().toUpperCase(Locale.ROOT);
    lock();
    var previous =
        db.query(
            "SELECT * FROM orders WHERE user_id=? AND idempotency_key=?",
            OrderEngine::row,
            userId,
            key);
    if (!previous.isEmpty()) {
      Order old = previous.getFirst();
      if (old.side() != body.side()
          || old.type() != body.type()
          || !old.symbol().equals(symbol)
          || old.quantity() != body.quantity()
          || !samePrice(old.limitPrice(), body.limitPrice()))
        throw ApiException.conflict(
            "IDEMPOTENCY_CONFLICT", "La clave ya se usó para otra solicitud.");
      return new Created(old, true);
    }
    Quote quote = freshQuote(symbol);
    if (body.type() == OrderType.MARKET && quote == null)
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "QUOTE_UNAVAILABLE",
          "No hay cotización reciente; no se confirmó la operación.");
    BigDecimal reservePrice = body.type() == OrderType.LIMIT ? body.limitPrice() : quote.price();
    Instant now = clock.instant();
    Order order =
        new Order(
            UUID.randomUUID(),
            userId,
            body.side(),
            body.type(),
            symbol,
            body.quantity(),
            body.limitPrice(),
            body.side() == Side.BUY
                ? reservePrice.multiply(BigDecimal.valueOf(body.quantity()))
                : BigDecimal.ZERO,
            Status.PENDING,
            null,
            now,
            now);
    trading.reserve(
        order); // Any failure rolls back the order, reservation, events and projections.
    db.update(
        "INSERT INTO"
            + " orders(id,user_id,idempotency_key,side,order_type,symbol,quantity,limit_price,reserved_amount,status,created_at,updated_at)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        order.id(),
        userId,
        key,
        order.side().name(),
        order.type().name(),
        symbol,
        order.quantity(),
        order.limitPrice(),
        order.reservedAmount(),
        order.status().name(),
        sqlTime(now),
        sqlTime(now));
    if (order.type() == OrderType.LIMIT) emit("OrderPending", order, null);
    if (quote != null && matches(order, quote.price())) execute(order, quote.price());
    return new Created(owned(order.id(), userId), false);
  }

  @Transactional(readOnly = true)
  public Order owned(UUID id, UUID userId) {
    return db
        .query("SELECT * FROM orders WHERE id=? AND user_id=?", OrderEngine::row, id, userId)
        .stream()
        .findFirst()
        .orElseThrow(
            () ->
                new ApiException(
                    HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "No se encontró la orden."));
  }

  @Transactional(readOnly = true)
  public List<Order> list(UUID userId, int limit, int offset) {
    return db.query(
        "SELECT * FROM orders WHERE user_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",
        OrderEngine::row,
        userId,
        limit,
        offset);
  }

  @Transactional
  public Order cancel(UUID id, UUID userId) {
    lock();
    Order order = owned(id, userId);
    if (order.status() == Status.CANCELLED) return order; // Idempotent release.
    if (order.status() != Status.PENDING)
      throw ApiException.conflict("ORDER_NOT_PENDING", "Una orden ejecutada no se puede cancelar.");
    trading.release(order);
    db.update(
        "UPDATE orders SET status='CANCELLED',updated_at=? WHERE id=? AND status='PENDING'",
        sqlTime(clock.instant()),
        id);
    emit("OrderCancelled", owned(id, userId), null);
    return owned(id, userId);
  }

  @Transactional
  public QuoteResult onQuote(QuoteEvent event) {
    // PostgreSQL/H2 timestamps persist microseconds, not Java nanoseconds.
    event =
        new QuoteEvent(
            event.eventId(),
            event.symbol(),
            event.currentPrice(),
            event.timestamp().truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    lock();
    String symbol = event.symbol().toUpperCase(Locale.ROOT);
    var seen =
        db.query(
            "SELECT symbol,current_price,quoted_at FROM processed_events WHERE event_id=?",
            (rs, n) ->
                new Quote(
                    rs.getString("symbol"),
                    rs.getBigDecimal("current_price"),
                    instant(rs, "quoted_at")),
            event.eventId());
    if (!seen.isEmpty()) {
      Quote old = seen.getFirst();
      if (!old.symbol().equals(symbol)
          || !samePrice(old.price(), event.currentPrice())
          || !old.at().equals(event.timestamp()))
        throw ApiException.conflict("EVENT_ID_CONFLICT", "eventId ya se usó con otros datos.");
      return new QuoteResult(true, false, 0);
    }
    Instant now = clock.instant();
    if (event.timestamp().isBefore(now.minusSeconds(maxAge))
        || event.timestamp().isAfter(now.plusSeconds(maxFuture)))
      throw new ApiException(
          HttpStatus.BAD_REQUEST,
          "INVALID_QUOTE_TIME",
          "Cotización caducada o demasiado adelantada.");
    db.update(
        "INSERT INTO processed_events(event_id,symbol,current_price,quoted_at) VALUES (?,?,?,?)",
        event.eventId(),
        symbol,
        event.currentPrice(),
        sqlTime(event.timestamp()));
    Quote previous = quote(symbol);
    if (previous != null && !event.timestamp().isAfter(previous.at()))
      return new QuoteResult(false, true, 0);
    if (previous == null)
      db.update(
          "INSERT INTO quotes(symbol,current_price,quoted_at,event_id) VALUES (?,?,?,?)",
          symbol,
          event.currentPrice(),
          sqlTime(event.timestamp()),
          event.eventId());
    else
      db.update(
          "UPDATE quotes SET current_price=?,quoted_at=?,event_id=? WHERE symbol=?",
          event.currentPrice(),
          sqlTime(event.timestamp()),
          event.eventId(),
          symbol);
    int executed = 0;
    for (Order order :
        db.query(
            "SELECT * FROM orders WHERE status='PENDING' AND symbol=? ORDER BY created_at,id",
            OrderEngine::row,
            symbol)) {
      if (matches(order, event.currentPrice())) {
        execute(order, event.currentPrice());
        executed++;
      }
    }
    return new QuoteResult(false, false, executed);
  }

  private void execute(Order order, BigDecimal price) {
    trading.settle(order, price);
    int changed =
        db.update(
            "UPDATE orders SET status='EXECUTED',execution_price=?,updated_at=? WHERE id=? AND"
                + " status='PENDING'",
            price,
            sqlTime(clock.instant()),
            order.id());
    if (changed != 1) throw ApiException.conflict("ORDER_CHANGED", "El estado de la orden cambió.");
    emit("OrderExecuted", owned(order.id(), order.userId()), price);
  }

  private record Quote(String symbol, BigDecimal price, Instant at) {}

  private Quote quote(String symbol) {
    return db
        .query(
            "SELECT symbol,current_price,quoted_at FROM quotes WHERE symbol=?",
            (rs, n) ->
                new Quote(
                    rs.getString("symbol"),
                    rs.getBigDecimal("current_price"),
                    instant(rs, "quoted_at")),
            symbol)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private Quote freshQuote(String symbol) {
    Quote quote = quote(symbol);
    return quote != null && !quote.at().isBefore(clock.instant().minusSeconds(maxAge))
        ? quote
        : null;
  }

  private void emit(String type, Order order, BigDecimal price) {
    UUID eventId = UUID.randomUUID();
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("orderId", order.id());
    data.put("userId", order.userId());
    data.put("side", order.side());
    data.put("symbol", order.symbol());
    data.put("quantity", order.quantity());
    BigDecimal estimate =
        price != null
            ? price.multiply(BigDecimal.valueOf(order.quantity()))
            : order.limitPrice() != null
                ? order.limitPrice().multiply(BigDecimal.valueOf(order.quantity()))
                : order.reservedAmount();
    data.put("estimatedAmount", estimate);
    data.put("status", order.status());
    data.put("orderType", order.type());
    if (order.limitPrice() != null) data.put("limitPrice", order.limitPrice());
    if (price != null) data.put("executionPrice", price);
    try {
      db.update(
          "INSERT INTO outbox(event_id,event_type,occurred_at,payload) VALUES (?,?,?,?)",
          eventId,
          type,
          sqlTime(clock.instant()),
          mapper.writeValueAsString(data));
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Event serialization failed", ex);
    }
  }

  @Transactional(readOnly = true)
  public List<Map<String, Object>> events(long after, int limit) {
    return db.query(
        "SELECT * FROM outbox WHERE sequence_id>? ORDER BY sequence_id LIMIT ?",
        (rs, n) -> {
          Map<String, Object> entry = new LinkedHashMap<>();
          entry.put("sequence", rs.getLong("sequence_id"));
          entry.put("eventId", rs.getObject("event_id", UUID.class));
          entry.put("type", rs.getString("event_type"));
          entry.put("timestamp", instant(rs, "occurred_at"));
          try {
            entry.put("data", mapper.readTree(rs.getString("payload")));
          } catch (JsonProcessingException ex) {
            throw new SQLException("Invalid persisted event", ex);
          }
          return entry;
        },
        after,
        limit);
  }
}
