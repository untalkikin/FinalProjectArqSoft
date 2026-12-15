package com.stockmarket.marketservice.simulator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tarea periódica del simulador. Usa retraso fijo: el siguiente tick empieza {@code interval-ms} después de que
 * termine el anterior, así nunca se solapan. Se desactiva con {@code MARKET_SIMULATOR_ENABLED=false}.
 */
@Component
@ConditionalOnProperty(prefix = "app.market.simulator", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SimulatorScheduler {

    private static final Logger log = LoggerFactory.getLogger(SimulatorScheduler.class);

    private final PriceSimulator simulator;
    private final SimulatorState state;

    public SimulatorScheduler(PriceSimulator simulator, SimulatorState state) {
        this.simulator = simulator;
        this.state = state;
    }

    @Scheduled(fixedDelayString = "${app.market.simulator.interval-ms:5000}",
            initialDelayString = "${app.market.simulator.initial-delay-ms:5000}")
    public void run() {
        if (!state.isRunning()) {
            return;
        }
        try {
            PriceSimulator.TickResult result = simulator.tick();
            result.quotes().forEach(q -> log.info("{} {} ({}{}%)", q.symbol(), q.currentPrice(),
                    q.changePercent().signum() >= 0 ? "+" : "", q.changePercent()));
        } catch (RuntimeException e) {
            // Fallo controlado (p. ej. BD caída): el tick se revierte completo y se reintenta en el siguiente ciclo.
            log.warn("Tick del simulador fallido, se reintentará: {}", e.getMessage());
        }
    }
}
