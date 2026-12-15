package com.stockmarket.marketservice.simulator;

import com.stockmarket.marketservice.alert.AlertService;
import com.stockmarket.marketservice.config.MarketProperties;
import com.stockmarket.marketservice.event.MarketEventStore;
import com.stockmarket.marketservice.event.MarketEventType;
import com.stockmarket.marketservice.stock.Stock;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Único punto por el que cambia un precio (simulador o precio controlado del administrador): actualiza la acción,
 * registra PRICE_UPDATED y evalúa las alertas del símbolo, todo en la transacción del llamador.
 */
@Service
public class PriceUpdateService {

    private final MarketEventStore events;
    private final AlertService alerts;
    private final MarketProperties props;

    public PriceUpdateService(MarketEventStore events, AlertService alerts, MarketProperties props) {
        this.events = events;
        this.alerts = alerts;
        this.props = props;
    }

    /** @return número de alertas disparadas por este cambio */
    @Transactional(propagation = Propagation.MANDATORY)
    public int apply(Stock lockedStock, BigDecimal newPrice, OffsetDateTime now) {
        lockedStock.applyPrice(newPrice, now, props.sessionZone());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("symbol", lockedStock.getSymbol());
        data.put("currentPrice", lockedStock.getCurrentPrice());
        data.put("previousPrice", lockedStock.getPreviousPrice());
        data.put("timestamp", now);
        events.append(MarketEventType.PRICE_UPDATED, lockedStock.getSymbol(), now, data);

        return alerts.evaluate(lockedStock, now);
    }
}
