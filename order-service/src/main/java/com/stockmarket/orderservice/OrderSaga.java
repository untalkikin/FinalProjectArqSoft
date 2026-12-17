package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.*;
import com.stockmarket.orderservice.OrderEngine.Begin;
import com.stockmarket.orderservice.OrderEngine.Confirmed;
import com.stockmarket.orderservice.OrderEngine.QuoteRecorded;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Saga orquestada por Order con Wallet y Portfolio. Nunca mantiene abierta una transacción mientras espera a otro
 * servicio: alterna pasos locales cortos ({@link OrderEngine}) con llamadas remotas idempotentes
 * ({@link TradingGateway}).
 *
 * <pre>
 * Crear:     beginCreate (RESERVING) → reserve remoto → confirmReserved (PENDING [→ EXECUTING])
 *            rechazo de negocio → REJECTED (409) · fallo técnico → sigue RESERVING (503, reintentable)
 * Ejecutar:  recordQuote (PENDING → EXECUTING) → settle remoto → completeExecution (EXECUTED)
 * Cancelar:  beginCancel (CANCELLING) → release remoto → completeCancel (CANCELLED)
 * Recuperar: RecoveryJob reintenta EXECUTING y CANCELLING (avance) y aborta RESERVING viejas (compensación)
 * </pre>
 *
 * Una ejecución nunca se compensa: el precio ya se alcanzó y es un hecho. Se reintenta hasta completarla
 * (recuperación hacia delante). Una reserva sin confirmar sí se compensa (se libera).
 */
@Service
public class OrderSaga {
  private static final Logger log = LoggerFactory.getLogger(OrderSaga.class);

  private final OrderEngine engine;
  private final TradingGateway trading;
  private final Duration reservationTimeout;
  private final Duration retryAfter;
  private final int maxAttempts;

  public OrderSaga(
      OrderEngine engine,
      TradingGateway trading,
      @Value("${app.saga.reservation-timeout-seconds:30}") long reservationTimeoutSeconds,
      @Value("${app.saga.retry-after-seconds:10}") long retryAfterSeconds,
      @Value("${app.saga.max-attempts:20}") int maxAttempts) {
    this.engine = engine;
    this.trading = trading;
    this.reservationTimeout = Duration.ofSeconds(reservationTimeoutSeconds);
    this.retryAfter = Duration.ofSeconds(retryAfterSeconds);
    this.maxAttempts = maxAttempts;
  }

  // ------------------------------------------------------------------ crear

  public Created create(UUID userId, String key, CreateOrder body) {
    Begin begin = engine.beginCreate(userId, key, body);
    Order order = begin.order();
    if (begin.existing()) {
      switch (order.status()) {
        case REJECTED ->
            // Misma clave, mismo resultado: se repite el rechazo original.
            throw ApiException.conflict(order.rejectionCode(), order.rejectionMessage());
        case ABORTING ->
            throw ApiException.conflict(
                "ORDER_IN_PROGRESS",
                "La solicitud anterior con esta Idempotency-Key se está deshaciendo; reintenta en unos"
                    + " segundos.");
        case RESERVING -> {
          // El intento anterior no obtuvo respuesta de Wallet/Portfolio: se retoma (reservar es idempotente).
          if (!engine.touchReserving(order.id())) return create(userId, key, body);
          log.info("Orden {} retomada por reintento del cliente", order.id());
          return reserveAndConfirm(order);
        }
        default -> {
          return new Created(order, true);
        }
      }
    }
    return reserveAndConfirm(order);
  }

  private Created reserveAndConfirm(Order order) {
    try {
      trading.reserve(order);
    } catch (TradingGateway.Rejected rejected) {
      engine.reject(order.id(), rejected.code(), rejected.getMessage());
      log.info("Orden {} rechazada: {} {}", order.id(), rejected.code(), rejected.getMessage());
      throw ApiException.conflict(rejected.code(), rejected.getMessage());
    } catch (TradingGateway.Unavailable unavailable) {
      engine.recordFailure(order.id(), unavailable.getMessage());
      log.warn("Orden {} sin confirmar (sigue RESERVING): {}", order.id(), unavailable.getMessage());
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "TRADING_DEPENDENCY_UNAVAILABLE",
          "Wallet/Portfolio no respondió; la orden no se confirmó. Reintenta con la misma"
              + " Idempotency-Key.");
    }
    Confirmed confirmed = engine.confirmReserved(order.id());
    if (confirmed == null) {
      Order current = engine.get(order.id());
      if (current.status() != Status.ABORTING && current.status() != Status.REJECTED)
        // Otra petición con la misma Idempotency-Key la confirmó primero: es la misma orden.
        return new Created(current, true);
      // RecoveryJob abortó la orden mientras esperábamos: lo reservado se devuelve (idempotente; Wallet y
      // Portfolio no vuelven a apartar una reserva ya liberada con el mismo orderId).
      releaseQuietly(order);
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "TRADING_DEPENDENCY_UNAVAILABLE",
          "La reserva tardó demasiado y la orden se descartó. Reintenta con otra Idempotency-Key.");
    }
    log.info(
        "Orden {} confirmada: {} {} {} x{}",
        order.id(),
        order.type(),
        order.side(),
        order.symbol(),
        order.quantity());
    if (confirmed.claimedPrice() != null) settle(confirmed.order(), confirmed.claimedPrice());
    return new Created(engine.get(order.id()), false);
  }

  // ------------------------------------------------------------------ ejecutar

  public QuoteResult onQuote(QuoteEvent event) {
    QuoteRecorded recorded = engine.recordQuote(event);
    for (Order order : recorded.claimed()) settle(order, order.executionPrice());
    return new QuoteResult(
        recorded.duplicate(), recorded.ignoredOlderQuote(), recorded.claimed().size());
  }

  /** Liquida una orden EXECUTING. Si falla, queda EXECUTING y RecoveryJob la reintenta. */
  void settle(Order order, BigDecimal price) {
    try {
      trading.settle(order, price);
      if (engine.completeExecution(order.id()))
        log.info(
            "Orden {} EJECUTADA: {} {} {} x{} @ {}",
            order.id(),
            order.side(),
            order.symbol(),
            order.userId(),
            order.quantity(),
            price);
    } catch (TradingGateway.Rejected | TradingGateway.Unavailable e) {
      engine.recordFailure(order.id(), e.getMessage());
      log.warn("Orden {} sigue EXECUTING (se reintentará): {}", order.id(), e.getMessage());
    }
  }

  // ------------------------------------------------------------------ cancelar

  public Order cancel(UUID id, UUID userId) {
    Order order = engine.beginCancel(id, userId);
    if (order.status() == Status.CANCELLED) return order;
    try {
      trading.release(order);
      engine.completeCancel(id);
      log.info("Orden {} CANCELADA; lo apartado se liberó", id);
    } catch (TradingGateway.Rejected | TradingGateway.Unavailable e) {
      engine.recordFailure(id, e.getMessage());
      throw new ApiException(
          HttpStatus.SERVICE_UNAVAILABLE,
          "CANCELLATION_PENDING",
          "La orden quedó CANCELLING: se completará sola cuando Wallet/Portfolio respondan.");
    }
    return engine.owned(id, userId);
  }

  // ------------------------------------------------------------------ recuperación (RecoveryJob)

  /** Reintenta lo que quedó a medias. Seguro de ejecutar en paralelo con las peticiones. */
  public void recover() {
    for (Order order : engine.stuck(Status.EXECUTING, retryAfter, maxAttempts))
      settle(order, order.executionPrice());
    for (Order order : engine.stuck(Status.CANCELLING, retryAfter, maxAttempts)) {
      try {
        trading.release(order);
        engine.completeCancel(order.id());
        log.info("Orden {} CANCELADA en un reintento", order.id());
      } catch (TradingGateway.Rejected | TradingGateway.Unavailable e) {
        engine.recordFailure(order.id(), e.getMessage());
      }
    }
    for (Order stale : engine.stuck(Status.RESERVING, reservationTimeout, Integer.MAX_VALUE)) {
      Order aborting = engine.beginAbort(stale.id(), stale.updatedAt().plusNanos(1000));
      if (aborting != null) abort(aborting);
    }
    for (Order order : engine.stuck(Status.ABORTING, retryAfter, maxAttempts)) abort(order);
  }

  private void abort(Order order) {
    try {
      trading.release(order);
      engine.completeAbort(order.id());
      log.info("Orden {} abortada: reserva sin confirmar liberada", order.id());
    } catch (TradingGateway.Rejected | TradingGateway.Unavailable e) {
      engine.recordFailure(order.id(), e.getMessage());
    }
  }

  private void releaseQuietly(Order order) {
    try {
      trading.release(order);
    } catch (RuntimeException e) {
      log.warn("No se pudo liberar la reserva de {}; RecoveryJob lo reintentará", order.id());
    }
  }
}
