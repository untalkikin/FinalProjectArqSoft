package com.stockmarket.marketservice.simulator;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/** Pausa/reanudación del tick periódico en tiempo de ejecución (no persiste entre reinicios). */
@Component
public class SimulatorState {

    private final AtomicBoolean running = new AtomicBoolean(true);

    public boolean isRunning() {
        return running.get();
    }

    public void setRunning(boolean value) {
        running.set(value);
    }
}
