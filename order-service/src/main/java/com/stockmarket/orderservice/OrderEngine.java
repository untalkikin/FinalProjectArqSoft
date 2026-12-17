package com.stockmarket.orderservice;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.orderservice.Models.*;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pasos LOCALES de la saga de órdenes: cada método es una transacción corta sobre la base de Order y nunca llama a
 * otro servicio. {@link OrderSaga} los encadena con las llamadas remotas a Wallet y Portfolio.
 *
 * <p>Cada transición se protege con su estado de origen ({@code WHERE status = ...}): si dos hilos (petición, poller
 * de Market, RecoveryJob) compiten por la misma orden, solo uno la mueve y solo él emite el evento.
 */
@Service
public class OrderEngine {
  private final JdbcTemplate db;
  private final ObjectMapper mapper;
  private final Clock clock;
  private final long maxAge;
  private final long maxFuture;

  public OrderEngine(
      JdbcTemplate db,
      ObjectMapper mapper,
      Clock clock,
      @Value("${app.quotes.max-age-seconds:300}") long maxAge,
      @Value("${app.quotes.max-future-seconds:30}") long maxFuture) {
    this.db = db;
    this.mapper = mapper;
    this.clock = clock;
    if (maxAge < 1 || maxFuture < 0)
      throw new IllegalArgumentException("Invalid quote time limits");
    this.maxAge = maxAge;
    this.maxFuture = maxFuture;
  }

  /** Resultado de registrar la intención de una orden. {@code existing}: la Idempotency-Key ya se usó. */
  public record Begin(Order order, boolean existing, BigDecimal quotedPrice) {}

  /** Orden ya reservada. {@code claimedPrice}: si no es nulo, se ejecuta de inmediato a ese precio. */
  public record Confirmed(Order order, BigDecimal claimedPrice) {}

  /** Cotización registrada y órdenes que pasaron a EXECUTING con ella. */
  public record QuoteRecorded(boolean duplicate, boolean ignoredOlderQuote, List<Order> claimed) {}

  // Compromiso académico deliberado: serializa las escrituras del motor entre todas las instancias. A diferencia de
  // synchronized, este bloqueo cubre varios procesos y se libera con el rollback.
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
        rs.getString("rejection_code"),
        rs.getString("rejection_message"),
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

  // ------------------------------------------------------------------ crear

  /**
   * Paso 1 de la creación: valida, resuelve la idempotencia y guarda la orden en RESERVING (aún sin reservar nada).
   * Si la clave ya se usó con los mismos datos, devuelve la orden existente.
   */
  @Transactional
  public Begin beginCreate(UUID userId, String key, CreateOrder body) {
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
      return new Begin(old, true, quotedPrice(old.id()));
    }
    // El catálogo es el de Market: Order solo conoce los símbolos que Market le ha cotizado.
    Quote last = quote(symbol);
    if (last == null)
      throw new ApiException(
          HttpStatus.BAD_REQUEST,
          "UNKNOWN_SYMBOL",
          "El símbolo " + symbol + " no está en el catálogo de Market (aún no tiene cotización).");
    Quote quote = freshQuote(symbol);
    if (body.type() == OrderType.MARKET && quote == null)
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "QUOTE_UNAVAILABLE",
          "No hay cotización reciente; no se confirmó la operación.");
    BigDecimal quoted = body.type() == OrderType.MARKET ? quote.price() : null;
    BigDecimal reservePrice = body.type() == OrderType.LIMIT ? body.limitPrice() : quoted;
    Instant now = clock.instant();
    UUID id = UUID.randomUUID();
    BigDecimal reserved =
        body.side() == Side.BUY
            ? reservePrice.multiply(BigDecimal.valueOf(body.quantity()))
            : BigDecimal.ZERO;
    db.update(
        "INSERT INTO orders(id,user_id,idempotency_key,side,order_type,symbol,quantity,limit_price,"
            + "quoted_price,reserved_amount,status,created_at,updated_at)"
            + " VALUES (?,?,?,?,?,?,?,?,?,?,'RESERVING',?,?)",
        id,
        userId,
        key,
        body.side().name(),
        body.type().name(),
        symbol,
        body.quantity(),
        body.limitPrice(),
        quoted,
        reserved,
        sqlTime(now),
        sqlTime(now));
    return new Begin(get(id), false, quoted);
  }

  /** Un reintento del cliente retoma una orden RESERVING: renueva su plazo antes de que RecoveryJob la aborte. */
  @Transactional
  public boolean touchReserving(UUID id) {
    return db.update(
            "UPDATE orders SET updated_at=? WHERE id=? AND status='RESERVING'",
            sqlTime(clock.instant()),
            id)
        == 1;
  }

  /**
   * Paso 2: Wallet/Portfolio confirmaron la reserva. RESERVING → PENDING y, si el precio ya es favorable (o es
   * MARKET), la orden pasa directamente a EXECUTING. Devuelve {@code null} si la orden ya no estaba en RESERVING
   * (RecoveryJob la abortó): el llamador debe compensar.
   */
  @Transactional
  public Confirmed confirmReserved(UUID id) {
    lock();
    Order order = get(id);
    if (order.status() != Status.RESERVING) return null;
    db.update(
        "UPDATE orders SET status='PENDING',updated_at=?,last_error=NULL WHERE id=?",
        sqlTime(clock.instant()),
        id);
    if (order.type() == OrderType.LIMIT) emit("OrderPending", get(id), null);
    BigDecimal claim = null;
    if (order.type() == OrderType.MARKET) claim = quotedPrice(id);
    else {
      Quote quote = freshQuote(order.symbol());
      if (quote != null && matches(order, quote.price())) claim = quote.price();
    }
    if (claim != null) claimExecution(id, claim);
    return new Confirmed(get(id), claim);
  }

  /** Rechazo definitivo de negocio (saldo o títulos insuficientes): no se reservó nada. */
  @Transactional
  public void reject(UUID id, String code, String message) {
    lock();
    int changed =
        db.update(
            "UPDATE orders SET status='REJECTED',rejection_code=?,rejection_message=?,updated_at=?"
                + " WHERE id=? AND status IN ('RESERVING','ABORTING')",
            code,
            truncate(message, 300),
            sqlTime(clock.instant()),
            id);
    if (changed == 1) emit("OrderRejected", get(id), null);
  }

  // ------------------------------------------------------------------ abortar reservas sin respuesta

  /** RecoveryJob: una orden RESERVING sin noticias desde {@code cutoff} se aborta (luego se libera la reserva). */
  @Transactional
  public Order beginAbort(UUID id, Instant cutoff) {
    lock();
    int changed =
        db.update(
            "UPDATE orders SET status='ABORTING',updated_at=? WHERE id=? AND status='RESERVING' AND"
                + " updated_at<?",
            sqlTime(clock.instant()),
            id,
            sqlTime(cutoff));
    return changed == 1 ? get(id) : null;
  }

  @Transactional
  public void completeAbort(UUID id) {
    reject(
        id,
        "RESERVATION_ABORTED",
        "Wallet/Portfolio no respondió a tiempo; la orden se descartó y lo apartado se liberó.");
  }

  // ------------------------------------------------------------------ ejecutar

  private void claimExecution(UUID id, BigDecimal price) {
    db.update(
        "UPDATE orders SET status='EXECUTING',execution_price=?,updated_at=? WHERE id=? AND"
            + " status='PENDING'",
        price,
        sqlTime(clock.instant()),
        id);
  }

  /** Wallet cobró/abonó y Portfolio actualizó la posición: EXECUTING → EXECUTED. */
  @Transactional
  public boolean completeExecution(UUID id) {
    lock();
    int changed =
        db.update(
            "UPDATE orders SET status='EXECUTED',updated_at=?,last_error=NULL WHERE id=? AND"
                + " status='EXECUTING'",
            sqlTime(clock.instant()),
            id);
    if (changed == 1) {
      Order order = get(id);
      emit("OrderExecuted", order, order.executionPrice());
    }
    return changed == 1;
  }

  // ------------------------------------------------------------------ cancelar

  /** Paso 1 de la cancelación: PENDING → CANCELLING. Una orden ya cancelada (o cancelándose) se devuelve tal cual. */
  @Transactional
  public Order beginCancel(UUID id, UUID userId) {
    lock();
    Order order = owned(id, userId);
    switch (order.status()) {
      case CANCELLED, CANCELLING -> {
        return order;
      }
      case PENDING -> {
        db.update(
            "UPDATE orders SET status='CANCELLING',updated_at=? WHERE id=? AND status='PENDING'",
            sqlTime(clock.instant()),
            id);
        return get(id);
      }
      case EXECUTING, EXECUTED ->
          throw ApiException.conflict(
              "ORDER_NOT_PENDING", "Una orden ejecutada (o ejecutándose) no se puede cancelar.");
      default ->
          throw ApiException.conflict(
              "ORDER_NOT_PENDING", "La orden está " + order.status() + "; no se puede cancelar.");
    }
  }

  /** Wallet/Portfolio liberaron lo apartado: CANCELLING → CANCELLED. */
  @Transactional
  public void completeCancel(UUID id) {
    lock();
    int changed =
        db.update(
            "UPDATE orders SET status='CANCELLED',updated_at=?,last_error=NULL WHERE id=? AND"
                + " status='CANCELLING'",
            sqlTime(clock.instant()),
            id);
    if (changed == 1) emit("OrderCancelled", get(id), null);
  }

  // ------------------------------------------------------------------ fallos técnicos y recuperación

  /** Anota un fallo técnico; la orden queda en su estado transitorio y RecoveryJob la reintenta. */
  @Transactional
  public void recordFailure(UUID id, String error) {
    db.update(
        "UPDATE orders SET attempts=attempts+1,last_error=?,updated_at=? WHERE id=?",
        truncate(error, 300),
        sqlTime(clock.instant()),
        id);
  }

  /** Órdenes en un estado transitorio sin cambios desde {@code olderThan}, con reintentos disponibles. */
  @Transactional(readOnly = true)
  public List<Order> stuck(Status status, Duration olderThan, int maxAttempts) {
    return db.query(
        "SELECT * FROM orders WHERE status=? AND updated_at<? AND attempts<? ORDER BY updated_at LIMIT 50",
        OrderEngine::row,
        status.name(),
        sqlTime(clock.instant().minus(olderThan)),
        maxAttempts);
  }

  // ------------------------------------------------------------------ cotizaciones

  /**
   * Registra una cotización de Market (deduplicada por eventId, sin retroceder a precios más viejos) y pasa a
   * EXECUTING las órdenes PENDING que ya pueden ejecutarse. La liquidación remota la hace {@link OrderSaga}.
   */
  @Transactional
  public QuoteRecorded recordQuote(QuoteEvent event) {
    // PostgreSQL/H2 guardan microsegundos, no los nanosegundos de Java.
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
      return new QuoteRecorded(true, false, List.of());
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
      return new QuoteRecorded(false, true, List.of());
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
    List<Order> claimed = new ArrayList<>();
    for (Order order :
        db.query(
            "SELECT * FROM orders WHERE status='PENDING' AND symbol=? ORDER BY created_at,id",
            OrderEngine::row,
            symbol)) {
      if (matches(order, event.currentPrice())) {
        claimExecution(order.id(), event.currentPrice());
        claimed.add(get(order.id()));
      }
    }
    return new QuoteRecorded(false, false, claimed);
  }

  // ------------------------------------------------------------------ lecturas

  @Transactional(readOnly = true)
  public Order get(UUID id) {
    return db.query("SELECT * FROM orders WHERE id=?", OrderEngine::row, id).stream()
        .findFirst()
        .orElseThrow(
            () ->
                new ApiException(
                    HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "No se encontró la orden."));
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

  private BigDecimal quotedPrice(UUID id) {
    return db.queryForObject("SELECT quoted_price FROM orders WHERE id=?", BigDecimal.class, id);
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

  private static String truncate(String value, int max) {
    return value == null || value.length() <= max ? value : value.substring(0, max);
  }

  // ------------------------------------------------------------------ outbox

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
    if (order.rejectionCode() != null) data.put("rejectionCode", order.rejectionCode());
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
