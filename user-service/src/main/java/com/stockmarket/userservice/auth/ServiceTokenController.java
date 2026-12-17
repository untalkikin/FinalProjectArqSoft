package com.stockmarket.userservice.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.stockmarket.userservice.error.ApiException;
import com.stockmarket.userservice.security.ServiceClientProperties;
import com.stockmarket.userservice.security.ServiceClientProperties.Client;
import com.stockmarket.userservice.security.TokenService;
import com.stockmarket.userservice.security.TokenService.IssuedToken;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tokens de servicio (OAuth 2.0 <i>client credentials</i>, RFC 6749 §4.4) para las llamadas entre microservicios:
 * Order → Wallet/Portfolio/Market, Analytics → Order/Market. Ruta pública: la credencial es el par
 * {@code clientId}/{@code clientSecret}. El gateway puede no exponerla, porque solo la usan los servicios.
 */
@RestController
public class ServiceTokenController {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenController.class);

    /** {@code scope} opcional: subconjunto (separado por espacios) de los scopes del cliente. Sin él, todos. */
    public record ServiceTokenRequest(@NotBlank @Size(max = 100) String clientId,
                                      @NotBlank @Size(max = 200) String clientSecret,
                                      @Size(max = 500) String scope) {
    }

    public record ServiceTokenResponse(@JsonProperty("access_token") String accessToken,
                                       @JsonProperty("token_type") String tokenType,
                                       @JsonProperty("expires_in") long expiresIn,
                                       String scope) {
    }

    private final ServiceClientProperties clients;
    private final TokenService tokens;

    public ServiceTokenController(ServiceClientProperties clients, TokenService tokens) {
        this.clients = clients;
        this.tokens = tokens;
    }

    @PostMapping(path = "/api/v1/auth/service-token", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ServiceTokenResponse> issue(@Valid @RequestBody ServiceTokenRequest request) {
        tokens.ensureAvailable();
        Client client = clients.authenticate(request.clientId(), request.clientSecret()).orElseThrow(() -> {
            log.warn("Token de servicio rechazado para clientId={}", request.clientId());
            return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CLIENT",
                    "clientId o clientSecret incorrectos");
        });
        List<String> granted = grantedScopes(client, request.scope());
        IssuedToken token = tokens.issueServiceToken(request.clientId(), granted);
        log.info("Token de servicio emitido clientId={} scope=\"{}\"", request.clientId(), String.join(" ", granted));
        // RFC 6749 §5.1: las respuestas con tokens no se guardan en caché.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ServiceTokenResponse(
                token.value(), "Bearer", tokens.serviceTtlSeconds(), String.join(" ", granted)));
    }

    /** Un cliente nunca obtiene un scope que no tiene asignado (RFC 6749 §3.3: {@code invalid_scope}). */
    private static List<String> grantedScopes(Client client, String requested) {
        if (!StringUtils.hasText(requested)) {
            return client.scopes();
        }
        List<String> asked = Arrays.stream(requested.trim().split("\\s+")).distinct().toList();
        List<String> notAllowed = asked.stream().filter(s -> !client.scopes().contains(s)).toList();
        if (!notAllowed.isEmpty()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "INVALID_SCOPE",
                    "El cliente no tiene asignados los scopes: " + String.join(" ", notAllowed));
        }
        return asked;
    }
}
