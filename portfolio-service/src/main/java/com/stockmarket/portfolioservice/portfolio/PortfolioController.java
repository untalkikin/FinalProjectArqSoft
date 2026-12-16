package com.stockmarket.portfolioservice.portfolio;

import com.stockmarket.portfolioservice.security.CurrentUser;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/portfolio", produces = MediaType.APPLICATION_JSON_VALUE)
public class PortfolioController {

    private final PortfolioService service;
    private final CurrentUser currentUser;

    public PortfolioController(PortfolioService service, CurrentUser currentUser) {
        this.service = service;
        this.currentUser = currentUser;
    }

    /**
     * Portafolio del usuario del token. El {@code userId} sale SIEMPRE del JWT ({@code user_id}), nunca de la URL:
     * un inversionista no puede pedir el portafolio de otro.
     */
    @GetMapping("/me")
    public PortfolioResponse mine(@AuthenticationPrincipal Jwt jwt) {
        return service.valuation(currentUser.requireUserId(jwt));
    }

    /** Mejora secundaria: un ADMIN consulta el portafolio de cualquier usuario (rol exigido en SecurityConfig). */
    @GetMapping("/users/{userId}")
    public PortfolioResponse ofUser(@PathVariable("userId") UUID userId) {
        return service.valuation(userId);
    }
}
