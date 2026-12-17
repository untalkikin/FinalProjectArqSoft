package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.Order;
import com.stockmarket.orderservice.Models.Side;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * SOLO PRUEBAS. Doble de Wallet + Portfolio con sus mismas reglas (idempotencia por orderId, saldo y títulos
 * insuficientes, una reserva liberada no se vuelve a apartar) y fallos inyectables. Permite probar la saga sin
 * levantar los otros servicios; el código de producción usa siempre {@code HttpTradingGateway}.
 */
public class FakeTradingGateway implements TradingGateway {

  @TestConfiguration
  public static class Config {
    @Bean
    @Primary
    FakeTradingGateway fakeTradingGateway() {
      return new FakeTradingGateway();
    }
  }

  public static final UUID ANA = UUID.fromString("11111111-1111-4111-8111-111111111111");
  public static final UUID BRUNO = UUID.fromString("22222222-2222-4222-8222-222222222222");

  public final Map<UUID, BigDecimal> available = new ConcurrentHashMap<>();
  public final Map<String, Long> shares = new ConcurrentHashMap<>();
  private final Map<UUID, BigDecimal> reservedMoney = new ConcurrentHashMap<>();
  private final Map<UUID, Long> reservedShares = new ConcurrentHashMap<>();
  private final Set<UUID> released = ConcurrentHashMap.newKeySet();
  private final Set<UUID> settled = ConcurrentHashMap.newKeySet();
  public final List<String> calls = new CopyOnWriteArrayList<>();
  private final Deque<String> failures = new ArrayDeque<>();

  public synchronized void reset() {
    available.clear();
    shares.clear();
    reservedMoney.clear();
    reservedShares.clear();
    shareKeys.clear();
    released.clear();
    settled.clear();
    calls.clear();
    failures.clear();
    for (UUID user : List.of(ANA, BRUNO)) {
      available.put(user, new BigDecimal("10000"));
      for (String symbol : List.of("AAPL", "MSFT")) shares.put(key(user, symbol), 10L);
    }
  }

  /** La próxima llamada a esa operación ("reserve", "release", "settle") falla como si el servicio no respondiera. */
  public synchronized void failNext(String operation) {
    failures.add(operation);
  }

  public BigDecimal reservedMoney() {
    return reservedMoney.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  public long reservedShares() {
    return reservedShares.values().stream().mapToLong(Long::longValue).sum();
  }

  public long count(String operation) {
    return calls.stream().filter(c -> c.startsWith(operation + ":")).count();
  }

  static String key(UUID user, String symbol) {
    return user + ":" + symbol;
  }

  private void maybeFail(String operation) {
    if (failures.remove(operation))
      throw new Unavailable("FAKE: " + operation + " sin respuesta", null);
  }

  @Override
  public synchronized void reserve(Order order) {
    calls.add("reserve:" + order.id());
    maybeFail("reserve");
    if (released.contains(order.id())) return; // como Wallet/Portfolio: replay de una reserva ya liberada
    if (order.side() == Side.BUY) {
      if (reservedMoney.containsKey(order.id()) || settled.contains(order.id())) return;
      BigDecimal balance = available.get(order.userId());
      if (balance.compareTo(order.reservedAmount()) < 0)
        throw new Rejected("INSUFFICIENT_FUNDS", "Wallet: saldo insuficiente");
      available.put(order.userId(), balance.subtract(order.reservedAmount()));
      reservedMoney.put(order.id(), order.reservedAmount());
    } else {
      if (reservedShares.containsKey(order.id()) || settled.contains(order.id())) return;
      String k = key(order.userId(), order.symbol());
      long free = shares.getOrDefault(k, 0L) - reservedFor(k);
      if (free < order.quantity())
        throw new Rejected("INSUFFICIENT_POSITION", "Portfolio: títulos insuficientes");
      reservedShares.put(order.id(), (long) order.quantity());
      shareKeys.put(order.id(), k);
    }
  }

  private final Map<UUID, String> shareKeys = new ConcurrentHashMap<>();

  /** Títulos de la posición ya apartados por otras ventas pendientes (como reserved_quantity en Portfolio). */
  private long reservedFor(String k) {
    return reservedShares.entrySet().stream()
        .filter(e -> k.equals(shareKeys.get(e.getKey())))
        .mapToLong(Map.Entry::getValue)
        .sum();
  }

  @Override
  public synchronized void release(Order order) {
    calls.add("release:" + order.id());
    maybeFail("release");
    released.add(order.id());
    BigDecimal money = reservedMoney.remove(order.id());
    if (money != null) available.merge(order.userId(), money, BigDecimal::add);
    reservedShares.remove(order.id());
  }

  @Override
  public synchronized void settle(Order order, BigDecimal price) {
    calls.add("settle:" + order.id());
    maybeFail("settle");
    if (!settled.add(order.id())) return; // idempotente
    BigDecimal amount = price.multiply(BigDecimal.valueOf(order.quantity()));
    String k = key(order.userId(), order.symbol());
    if (order.side() == Side.BUY) {
      BigDecimal reserved = reservedMoney.remove(order.id());
      available.merge(order.userId(), reserved.subtract(amount), BigDecimal::add);
      shares.merge(k, (long) order.quantity(), Long::sum);
    } else {
      reservedShares.remove(order.id());
      shares.merge(k, (long) -order.quantity(), Long::sum);
      available.merge(order.userId(), amount, BigDecimal::add);
    }
  }
}
