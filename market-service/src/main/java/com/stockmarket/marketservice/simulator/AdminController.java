package com.stockmarket.marketservice.simulator;

import com.stockmarket.marketservice.config.MarketProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Administración del simulador (rol ADMIN o scope market:admin, ver SecurityConfig). */
@RestController
@RequestMapping(path = "/api/v1/market/admin", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminController {

    private final PriceSimulator simulator;
    private final SimulatorState state;
    private final MarketProperties props;

    public AdminController(PriceSimulator simulator, SimulatorState state, MarketProperties props) {
        this.simulator = simulator;
        this.state = state;
        this.props = props;
    }

    public record SetPriceRequest(@NotNull @DecimalMin("0.01") @Digits(integer = 15, fraction = 2) BigDecimal price) {
    }

    public record SimulatorStatusRequest(@NotNull Boolean running) {
    }

    public record SimulatorStatus(boolean scheduled, boolean running, long intervalMs, BigDecimal maxStepPercent) {
    }

    /** Precio controlado: fija el precio de una acción, registra el evento y evalúa sus alertas. */
    @PutMapping(path = "/stocks/{symbol}/price", consumes = MediaType.APPLICATION_JSON_VALUE)
    public PriceSimulator.TickResult setPrice(@PathVariable("symbol") String symbol,
                                              @Valid @RequestBody SetPriceRequest request) {
        return simulator.setPrice(symbol, request.price());
    }

    /** Ejecuta un tick del simulador ahora (no espera al siguiente ciclo). */
    @PostMapping("/simulator/tick")
    public PriceSimulator.TickResult tick() {
        return simulator.tick();
    }

    @GetMapping("/simulator")
    public SimulatorStatus status() {
        return currentStatus();
    }

    /** Pausa o reanuda el tick periódico (útil para una demo con precios controlados). */
    @PutMapping(path = "/simulator", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SimulatorStatus update(@Valid @RequestBody SimulatorStatusRequest request) {
        state.setRunning(request.running());
        return currentStatus();
    }

    private SimulatorStatus currentStatus() {
        return new SimulatorStatus(props.simulator().enabled(), state.isRunning(),
                props.simulator().intervalMs(), props.simulator().maxStepPercent());
    }
}
