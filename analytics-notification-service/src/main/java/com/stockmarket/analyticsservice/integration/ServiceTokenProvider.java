package com.stockmarket.analyticsservice.integration;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Token de servicio de Analytics (client credentials contra el User Service, {@code POST /api/v1/auth/service-token}).
 * Se guarda en memoria y se renueva 60 s antes de caducar; un 401 de un productor lo descarta.
 * Scopes: {@code orders:events:read market:events:read}.
 */
@Component
public class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);

    private final RestClient rest;
    private final IntegrationProperties.Auth auth;
    private final Clock clock;
    private String token;
    private Instant expiresAt = Instant.EPOCH;

    public ServiceTokenProvider(IntegrationProperties props, RestClient.Builder builder, Clock clock) {
        this.auth = props.auth();
        this.clock = clock;
        this.rest = auth.baseUrl() == null || auth.baseUrl().isBlank()
                ? null
                : HttpClients.create(builder, auth.baseUrl(), props.timeoutMs(), "user-service");
    }

    public synchronized String token() {
        if (rest == null) {
            throw new IllegalStateException("USER_SERVICE_URL no configurada");
        }
        if (token == null || clock.instant().isAfter(expiresAt.minusSeconds(60))) {
            refresh();
        }
        return token;
    }

    public synchronized void invalidate() {
        token = null;
    }

    private void refresh() {
        try {
            JsonNode body = rest.post()
                    .uri("/api/v1/auth/service-token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("clientId", auth.clientId(), "clientSecret", auth.clientSecret()))
                    .retrieve()
                    .body(JsonNode.class);
            token = body.get("access_token").asText();
            expiresAt = clock.instant().plusSeconds(body.get("expires_in").asLong());
            log.info("Token de servicio obtenido (scope \"{}\")", body.path("scope").asText());
        } catch (RestClientException | NullPointerException e) {
            throw new IllegalStateException(
                    "No se pudo obtener el token de servicio del User Service: " + e.getMessage(), e);
        }
    }
}
