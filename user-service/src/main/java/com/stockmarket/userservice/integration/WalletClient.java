package com.stockmarket.userservice.integration;

import com.stockmarket.userservice.error.ApiException;
import com.stockmarket.userservice.logging.OutboundLoggingInterceptor;
import com.stockmarket.userservice.security.TokenService;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Integración User → Wallet: al registrarse un inversionista se abre su cartera con
 * {@code PUT /internal/v1/wallet/accounts/{userId}} (idempotente: 201 la primera vez, 200 después).
 *
 * <p>Se llama dentro de la transacción del registro, después de reservar el email: si Wallet no responde, el registro
 * se revierte y el cliente recibe 503 ({@code WALLET_UNAVAILABLE}). Así no quedan usuarios que no pueden operar
 * porque no tienen cartera. Si el commit fallara después de abrir la cartera, queda una cartera sin usuario: es
 * inofensiva (nadie puede obtener un token con ese {@code userId}) y un reintento la reutiliza.
 *
 * <p>El token de servicio lo firma el propio User Service (es el emisor), con el scope {@code wallet:write}.
 */
@Component
public class WalletClient {

    @ConfigurationProperties(prefix = "app.integration.wallet")
    public record Properties(String baseUrl,
                             @DefaultValue("wallet:write") String writeScope,
                             @DefaultValue("3000") long timeoutMs) {

        boolean enabled() {
            return StringUtils.hasText(baseUrl);
        }
    }

    static final String CLIENT_ID = "user-service";
    private static final Logger log = LoggerFactory.getLogger(WalletClient.class);

    private final Properties props;
    private final TokenService tokens;
    private final RestClient rest;

    public WalletClient(Properties props, TokenService tokens, RestClient.Builder builder) {
        this.props = props;
        this.tokens = tokens;
        if (!props.enabled()) {
            log.warn("WALLET_BASE_URL no configurado: los usuarios nuevos NO tendrán cartera en Wallet");
            this.rest = null;
            return;
        }
        Duration timeout = Duration.ofMillis(props.timeoutMs());
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(timeout).build());
        factory.setReadTimeout(timeout);
        this.rest = builder.clone()
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .requestInterceptor(new OutboundLoggingInterceptor("wallet"))
                .build();
    }

    /** Abre la cartera del usuario (saldo inicial: el configurado en Wallet). Idempotente por {@code userId}. */
    public void openAccount(UUID userId) {
        if (rest == null) {
            return;
        }
        String token = tokens.issueServiceToken(CLIENT_ID, List.of(props.writeScope())).value();
        try {
            rest.put()
                    .uri("/internal/v1/wallet/accounts/{userId}", userId)
                    .headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of())
                    .retrieve()
                    .toBodilessEntity();
            log.info("Cartera abierta en Wallet para userId={}", userId);
        } catch (RestClientException e) {
            log.warn("No se pudo abrir la cartera de userId={} en Wallet: {}", userId, e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "WALLET_UNAVAILABLE",
                    "No se pudo abrir la cartera del usuario en Wallet; el registro no se completó. Reintente.");
        }
    }
}
