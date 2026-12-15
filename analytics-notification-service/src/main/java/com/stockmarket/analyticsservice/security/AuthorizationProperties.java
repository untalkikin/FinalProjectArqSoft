package com.stockmarket.analyticsservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Permisos (prefijo {@code app.security}). {@code eventsScope} es el valor que debe aparecer en el claim
 * {@code scope}/{@code scp} del token de servicio de Order o Market para publicar eventos.
 */
@ConfigurationProperties(prefix = "app.security")
public record AuthorizationProperties(@DefaultValue("events:publish") String eventsScope) {

    public String eventsAuthority() {
        return "SCOPE_" + eventsScope;
    }
}
