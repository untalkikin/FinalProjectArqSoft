package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.Order;
import java.math.BigDecimal;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Fail closed until the team implements the agreed Wallet/Portfolio adapters. */
@Component
@Profile("!local & !test")
public class UnavailableTradingGateway implements TradingGateway {
  private void unavailable() {
    throw new ApiException(
        HttpStatus.SERVICE_UNAVAILABLE,
        "TRADING_DEPENDENCY_UNAVAILABLE",
        "Wallet/Portfolio no están integrados; no se confirmó la operación.");
  }

  public void reserve(Order order) {
    unavailable();
  }

  public void release(Order order) {
    unavailable();
  }

  public void settle(Order order, BigDecimal price) {
    unavailable();
  }
}
