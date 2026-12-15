package com.stockmarket.analyticsservice.dev;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockmarket.analyticsservice.security.IdentityProperties;
import com.stockmarket.analyticsservice.security.JwtProperties;
import com.stockmarket.analyticsservice.security.SecurityConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * SOLO PERFIL {@code local}. Simula al emisor de tokens (copia del de user-service, mismo secreto e issuer).
 * <ul>
 *   <li>Usuario: {@code POST /dev/tokens?userId=11111111-1111-4111-8111-111111111111}</li>
 *   <li>Servicio (Order/Market): {@code POST /dev/tokens?sub=order-service&scope=events:publish}</li>
 * </ul>
 */
@RestController
@Profile(SecurityConfig.LOCAL_PROFILE)
public class DevTokenController {

    private final JwtProperties props;
    private final IdentityProperties identity;
    private final NimbusJwtEncoder encoder;

    public DevTokenController(JwtProperties props, IdentityProperties identity) {
        if (props.usesJwkSet()) {
            throw new IllegalStateException("El emisor de tokens de desarrollo requiere JWT_SECRET (modo HS256)");
        }
        this.props = props;
        this.identity = identity;
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SecurityConfig.hmacKey(props)));
    }

    @PostMapping(path = "/dev/tokens", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> issue(@RequestParam(name = "sub", defaultValue = "local-ana") String sub,
                                     @RequestParam(name = "userId", required = false) UUID userId,
                                     @RequestParam(name = "scope", required = false) String scope,
                                     @RequestParam(name = "aud", required = false) String aud,
                                     @RequestParam(name = "ttlSeconds", defaultValue = "3600") long ttlSeconds) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(sub)
                .audience(List.of(StringUtils.hasText(aud) ? aud : props.audiences().get(0)))
                .issuedAt(now)
                .expiresAt(now.plus(Duration.ofSeconds(Math.min(Math.max(ttlSeconds, 1), 86_400))));
        if (userId != null) {
            claims.claim(identity.userIdClaim(), userId.toString());
        }
        if (StringUtils.hasText(scope)) {
            claims.claim("scope", scope);
        }
        String token = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("access_token", token);
        body.put("token_type", "Bearer");
        body.put("claims", claims.build().getClaims());
        return body;
    }
}
