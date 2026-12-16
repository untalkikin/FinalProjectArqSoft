package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.Order;
import java.math.BigDecimal;

/**
 * Integration port. Implementations MUST be atomic with the engine transaction or implement a
 * durable saga before enabling remote calls; see docs/contracts.md. No network adapter is silently
 * enabled by this academic contribution.
 */
public interface TradingGateway {
  void reserve(Order order);

  void release(Order order);

  void settle(Order order, BigDecimal executionPrice);
}
