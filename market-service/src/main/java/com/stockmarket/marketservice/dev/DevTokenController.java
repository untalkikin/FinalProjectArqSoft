package com.stockmarket.marketservice.dev;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockmarket.marketservice.security.AuthorizationProperties;
import com.stockmarket.marketservice.security.IdentityProperties;
import com.stockmarket.marketservice.security.JwtProperties;
import com.stockmarket.marketservice.security.SecurityConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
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
 * SOLO PERFIL {@code local}. Simula al emisor de tokens firmando JWT HS256 con JWT_SECRET (el mismo secreto por
 * defecto que el User Service, así un token sirve en ambos servicios). No forma parte del contrato OpenAPI.
 *
 * <ul>
 *   <li>{@code sub}: subject (por defecto {@code local-ana}, usuario semilla del User Service).</li>
 *   <li>{@code userId}: claim {@code user_id}. Por defecto el UUID de Ana si {@code sub=local-ana}.</li>
 *   <li>{@code roles}: roles separados por comas (por defecto {@code INVERSIONISTA}). Use {@code ADMIN} para
 *       administrar el simulador.</li>
 *   <li>{@code scope}: p. ej. {@code market:events:read} para simular un token de servicio.</li>
 *   <li>{@code aud}: sobrescribe la audiencia (para probar el rechazo).</li>
 * </ul>
 */
@RestController
@Profile(SecurityConfig.LOCAL_PROFILE)
public class DevTokenController {

    public static final String ANA_SUBJECT = "local-ana";
    public static final UUID ANA_USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    public static final String BRUNO_SUBJECT = "local-bruno";
    public static final UUID BRUNO_USER_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private final JwtProperties props;
    private final IdentityProperties identity;
    private final AuthorizationProperties authz;
    private final NimbusJwtEncoder encoder;

    public DevTokenController(JwtProperties props, IdentityProperties identity, AuthorizationProperties authz) {
        if (props.usesJwkSet()) {
            throw new IllegalStateException("El emisor de tokens de desarrollo requiere JWT_SECRET (modo HS256)");
        }
        this.props = props;
        this.identity = identity;
        this.authz = authz;
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SecurityConfig.hmacKey(props)));
    }

    @PostMapping(path = "/dev/tokens", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> issue(@RequestParam(name = "sub", defaultValue = ANA_SUBJECT) String sub,
                                     @RequestParam(name = "userId", required = false) UUID userId,
                                     @RequestParam(name = "roles", defaultValue = "INVERSIONISTA") String roles,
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
        UUID effectiveUserId = userId != null ? userId
                : ANA_SUBJECT.equals(sub) ? ANA_USER_ID
                : BRUNO_SUBJECT.equals(sub) ? BRUNO_USER_ID
                : null;
        if (effectiveUserId != null) {
            claims.claim(identity.userIdClaim(), effectiveUserId.toString());
        }
        List<String> roleList = Arrays.stream(roles.split(",")).map(String::trim).filter(r -> !r.isEmpty()).toList();
        if (!roleList.isEmpty()) {
            claims.claim(authz.rolesClaim(), roleList);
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
