package com.stockmarket.marketservice.config;

import java.math.BigDecimal;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración del mercado simulado (prefijo {@code app.market}).
 *
 * <ul>
 *   <li>{@code sessionZone}: zona horaria del "día bursátil". La variación porcentual se calcula contra el primer
 *       precio del día en esta zona ({@code openPrice}).</li>
 *   <li>{@code simulator.enabled}: activa la tarea periódica. Los ticks manuales del administrador funcionan siempre.</li>
 *   <li>{@code simulator.intervalMs}: milisegundos entre ticks (retraso fijo desde el fin del tick anterior).</li>
 *   <li>{@code simulator.maxStepPercent}: cambio máximo por tick, en porcentaje (+/-).</li>
 *   <li>{@code simulator.minPrice}: precio mínimo que puede generar el simulador.</li>
 *   <li>{@code simulator.seed}: semilla opcional para una secuencia reproducible.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.market")
public record MarketProperties(@DefaultValue("America/Mexico_City") ZoneId sessionZone,
                               @DefaultValue Simulator simulator) {

    public record Simulator(@DefaultValue("true") boolean enabled,
                            @DefaultValue("5000") long intervalMs,
                            @DefaultValue("5000") long initialDelayMs,
                            @DefaultValue("2.0") BigDecimal maxStepPercent,
                            @DefaultValue("1.00") BigDecimal minPrice,
                            Long seed) {

        public Simulator {
            if (intervalMs < 100) {
                throw new IllegalStateException("MARKET_SIMULATOR_INTERVAL_MS debe ser de al menos 100 ms");
            }
            if (maxStepPercent.signum() <= 0 || maxStepPercent.compareTo(BigDecimal.valueOf(50)) > 0) {
                throw new IllegalStateException("MARKET_SIMULATOR_MAX_STEP_PERCENT debe estar entre 0 (excluido) y 50");
            }
            if (minPrice.compareTo(new BigDecimal("0.01")) < 0) {
                throw new IllegalStateException("MARKET_SIMULATOR_MIN_PRICE debe ser de al menos 0.01");
            }
        }
    }
}
