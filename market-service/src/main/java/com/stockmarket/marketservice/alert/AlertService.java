package com.stockmarket.marketservice.alert;

import com.stockmarket.marketservice.error.MarketException;
import com.stockmarket.marketservice.event.MarketEventStore;
import com.stockmarket.marketservice.event.MarketEventType;
import com.stockmarket.marketservice.stock.PriceMath;
import com.stockmarket.marketservice.stock.QuoteService;
import com.stockmarket.marketservice.stock.Stock;
import com.stockmarket.marketservice.stock.StockRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Alertas de precio objetivo. Todas las operaciones que cambian el estado de una alerta bloquean antes la fila de
 * su acción ({@link StockRepository#findForUpdate}); los cambios de precio toman el mismo bloqueo. Por eso una
 * alerta se dispara una sola vez y nunca se dispara y cancela a la vez.
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private final PriceAlertRepository alerts;
    private final StockRepository stocks;
    private final MarketEventStore events;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    public AlertService(PriceAlertRepository alerts, StockRepository stocks, MarketEventStore events, Clock clock) {
        this.alerts = alerts;
        this.stocks = stocks;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Crea la alerta y la evalúa de inmediato con el precio actual: si el objetivo ya se cumple, se devuelve
     * TRIGGERED y se registra el evento.
     */
    @Transactional
    public AlertResponse create(UUID userId, CreateAlertRequest request) {
        String symbol = QuoteService.normalize(request.symbol());
        Stock stock = stocks.findForUpdate(symbol).orElseThrow(() -> MarketException.stockNotFound(symbol));
        OffsetDateTime now = OffsetDateTime.now(clock);
        var target = PriceMath.price(request.targetPrice());
        AlertCondition condition = request.condition() != null
                ? request.condition()
                : AlertCondition.inferFrom(target, stock.getCurrentPrice());
        PriceAlert alert = alerts.save(new PriceAlert(userId, symbol, target, condition, now));
        log.info("Alerta {} creada: {} {} {} (precio actual {})", alert.getId(), symbol, condition, target,
                stock.getCurrentPrice());
        if (alert.triggerIfMet(stock.getCurrentPrice(), now)) {
            recordTriggered(alert);
        }
        return AlertResponse.from(alert);
    }

    @Transactional(readOnly = true)
    public List<AlertResponse> list(UUID userId, AlertStatus status) {
        List<PriceAlert> result = status == null
                ? alerts.findByUserIdOrderByCreatedAtDesc(userId)
                : alerts.findByUserIdAndStatusOrderByCreatedAtDesc(userId, status);
        return result.stream().map(AlertResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public AlertResponse get(UUID userId, UUID alertId) {
        return alerts.findByIdAndUserId(alertId, userId).map(AlertResponse::from)
                .orElseThrow(MarketException::alertNotFound);
    }

    /** Cancela una alerta propia y activa. La alerta de otro usuario se trata como inexistente (404). */
    @Transactional
    public AlertResponse cancel(UUID userId, UUID alertId) {
        PriceAlert alert = alerts.findByIdAndUserId(alertId, userId).orElseThrow(MarketException::alertNotFound);
        // Bloqueo del símbolo y relectura: el estado leído arriba pudo cambiar por un tick concurrente.
        stocks.findForUpdate(alert.getSymbol());
        entityManager.refresh(alert);
        if (alert.getStatus() != AlertStatus.ACTIVE) {
            throw MarketException.alertNotActive(alert.getStatus().name());
        }
        alert.cancel(OffsetDateTime.now(clock));
        log.info("Alerta {} cancelada por su dueño", alertId);
        return AlertResponse.from(alert);
    }

    /**
     * Evalúa las alertas activas del símbolo con su nuevo precio. Debe llamarse dentro de la transacción que cambió
     * el precio y con la fila de la acción ya bloqueada.
     *
     * @return número de alertas disparadas
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int evaluate(Stock lockedStock, OffsetDateTime now) {
        int triggered = 0;
        for (PriceAlert alert : alerts.findBySymbolAndStatusOrderByCreatedAtAsc(lockedStock.getSymbol(),
                AlertStatus.ACTIVE)) {
            if (alert.triggerIfMet(lockedStock.getCurrentPrice(), now)) {
                recordTriggered(alert);
                triggered++;
            }
        }
        return triggered;
    }

    private void recordTriggered(PriceAlert alert) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertId", alert.getId());
        data.put("userId", alert.getUserId());
        data.put("symbol", alert.getSymbol());
        data.put("currentPrice", alert.getTriggeredPrice());
        data.put("targetPrice", alert.getTargetPrice());
        data.put("condition", alert.getCondition().name());
        data.put("timestamp", alert.getTriggeredAt());
        UUID eventId = events.append(MarketEventType.PRICE_ALERT_TRIGGERED, alert.getSymbol(),
                alert.getTriggeredAt(), data);
        log.info("ALERTA DISPARADA {} usuario={} {} {} objetivo={} precio={} evento={}", alert.getId(),
                alert.getUserId(), alert.getSymbol(), alert.getCondition(), alert.getTargetPrice(),
                alert.getTriggeredPrice(), eventId);
    }
}
