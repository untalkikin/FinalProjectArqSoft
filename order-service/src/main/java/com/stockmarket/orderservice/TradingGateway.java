package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.Order;
import java.math.BigDecimal;

/**
 * Puerto de integración con Wallet (dinero) y Portfolio (títulos). La implementación real es
 * {@code HttpTradingGateway}.
 *
 * <p>Reglas para quien lo usa ({@link OrderSaga}):
 *
 * <ul>
 *   <li>Se llama <b>fuera</b> de cualquier transacción de base de datos: una llamada HTTP no se puede deshacer con
 *       un rollback.
 *   <li>Todas las operaciones son idempotentes por {@code orderId}: reintentar es seguro.
 *   <li>{@link Rejected}: respuesta definitiva de negocio (saldo o títulos insuficientes). No se aplicó nada.
 *   <li>{@link Unavailable}: fallo técnico (timeout, 5xx, sin conexión). El resultado es desconocido: la saga debe
 *       reintentar o compensar.
 * </ul>
 */
public interface TradingGateway {

  /** BUY: Wallet aparta {@code reservedAmount}. SELL: Portfolio aparta {@code quantity} títulos. */
  void reserve(Order order);

  /** Devuelve lo apartado. Si no había nada apartado, no hace nada. */
  void release(Order order);

  /**
   * BUY: Wallet cobra {@code quantity × price} (devuelve el sobrante) y Portfolio suma los títulos. SELL: Portfolio
   * consume los títulos reservados y Wallet abona {@code quantity × price}.
   */
  void settle(Order order, BigDecimal price);

  /** Rechazo definitivo de negocio de Wallet o Portfolio (p. ej. {@code INSUFFICIENT_FUNDS}). */
  final class Rejected extends RuntimeException {
    private final String code;

    public Rejected(String code, String message) {
      super(message);
      this.code = code;
    }

    public String code() {
      return code;
    }
  }

  /** Fallo técnico: el servicio no respondió o respondió con error interno. Resultado desconocido. */
  final class Unavailable extends RuntimeException {
    public Unavailable(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
