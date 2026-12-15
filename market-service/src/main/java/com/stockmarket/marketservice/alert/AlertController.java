package com.stockmarket.marketservice.alert;

import com.stockmarket.marketservice.error.MarketException;
import com.stockmarket.marketservice.security.CurrentUser;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Alertas de precio objetivo del usuario autenticado. El userId sale SOLO del JWT (claim user_id). */
@RestController
@RequestMapping(path = "/api/v1/market/alerts", produces = MediaType.APPLICATION_JSON_VALUE)
public class AlertController {

    private final AlertService service;
    private final CurrentUser currentUser;

    public AlertController(AlertService service, CurrentUser currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AlertResponse> create(@AuthenticationPrincipal Jwt jwt,
                                                @Valid @RequestBody CreateAlertRequest request) {
        AlertResponse created = service.create(currentUser.requireUserId(jwt), request);
        return ResponseEntity.created(URI.create("/api/v1/market/alerts/" + created.alertId())).body(created);
    }

    @GetMapping
    public List<AlertResponse> list(@AuthenticationPrincipal Jwt jwt,
                                    @RequestParam(name = "status", required = false) String status) {
        return service.list(currentUser.requireUserId(jwt), parseStatus(status));
    }

    @GetMapping("/{alertId}")
    public AlertResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable("alertId") UUID alertId) {
        return service.get(currentUser.requireUserId(jwt), alertId);
    }

    @DeleteMapping("/{alertId}")
    public AlertResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable("alertId") UUID alertId) {
        return service.cancel(currentUser.requireUserId(jwt), alertId);
    }

    private static AlertStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return AlertStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw MarketException.badRequest("'status' debe ser ACTIVE, TRIGGERED o CANCELLED");
        }
    }
}
