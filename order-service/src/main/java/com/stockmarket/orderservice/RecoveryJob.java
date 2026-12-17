package com.stockmarket.orderservice;

import com.stockmarket.orderservice.logging.HttpLoggingFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Completa las sagas que quedaron a medias por un fallo de Wallet o Portfolio: termina ejecuciones y cancelaciones
 * pendientes y libera reservas que nunca se confirmaron. Ver {@link OrderSaga#recover()}.
 */
@Component
public class RecoveryJob {
  private static final Logger log = LoggerFactory.getLogger(RecoveryJob.class);

  private final OrderSaga saga;
  private final boolean enabled;

  public RecoveryJob(OrderSaga saga, @Value("${app.saga.recovery-enabled:true}") boolean enabled) {
    this.saga = saga;
    this.enabled = enabled;
  }

  @Scheduled(
      fixedDelayString = "${app.saga.recovery-interval-ms:10000}",
      initialDelayString = "${app.saga.recovery-interval-ms:10000}")
  public void run() {
    if (!enabled) return;
    MDC.put(HttpLoggingFilter.MDC_KEY, "recovery-" + HttpLoggingFilter.newCorrelationId());
    try {
      saga.recover();
    } catch (RuntimeException e) {
      log.warn("Recuperación de sagas fallida (se reintenta): {}", e.getMessage());
    } finally {
      MDC.remove(HttpLoggingFilter.MDC_KEY);
    }
  }
}
