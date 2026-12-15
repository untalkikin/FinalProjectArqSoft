package com.stockmarket.analyticsservice.analytics;

import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Resumen de actividad del mercado en un periodo. Son datos agregados (sin información personal), por eso basta
 * con un JWT de usuario válido.
 */
@RestController
public class AnalyticsController {

    private final AnalyticsService service;

    public AnalyticsController(AnalyticsService service) {
        this.service = service;
    }

    /**
     * @param from inicio incluido (ISO-8601). Por defecto, {@code to} menos 30 días
     * @param to fin excluido (ISO-8601). Por defecto, ahora
     * @param rankBy {@code operations} (por defecto), {@code quantity} o {@code amount}
     * @param top tamaño del ranking (1-10, por defecto 3)
     */
    @GetMapping(path = "/api/v1/analytics/summary", produces = MediaType.APPLICATION_JSON_VALUE)
    public SummaryResponse summary(
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to,
            @RequestParam(name = "rankBy", required = false) String rankBy,
            @RequestParam(name = "top", required = false) Integer top) {
        return service.summary(from, to, rankBy, top);
    }
}
