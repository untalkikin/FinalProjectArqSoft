package com.stockmarket.portfolioservice;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockmarket.portfolioservice.security.JwtProperties;
import com.stockmarket.portfolioservice.security.SecurityConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Firma JWT HS256 de prueba con el secreto del perfil local. */
public class TestTokens {

    public static final UUID ANA = UUID.fromString("11111111-1111-4111-8111-111111111111");
    public static final UUID BRUNO = UUID.fromString("22222222-2222-4222-8222-222222222222");
    public static final UUID ADMIN = UUID.fromString("33333333-3333-4333-8333-333333333333");

    private final JwtProperties props;
    private final NimbusJwtEncoder encoder;

    public TestTokens(JwtProperties props) {
        this.props = props;
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SecurityConfig.hmacKey(props)));
    }

    public String token(String sub, UUID userId, List<String> roles, String scope, String audience) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(props.issuer())
                .subject(sub)
                .audience(List.of(audience != null ? audience : props.audiences().get(0)))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(600));
        if (userId != null) {
            claims.claim("user_id", userId.toString());
        }
        if (roles != null && !roles.isEmpty()) {
            claims.claim("roles", roles);
        }
        if (scope != null) {
            claims.claim("scope", scope);
        }
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                .getTokenValue();
    }

    public String ana() {
        return token("local-ana", ANA, List.of("INVERSIONISTA"), null, null);
    }

    public String bruno() {
        return token("local-bruno", BRUNO, List.of("INVERSIONISTA"), null, null);
    }

    public String admin() {
        return token("local-admin", ADMIN, List.of("ADMIN"), null, null);
    }

    /** Token de servicio: sin user_id, sin roles, con scope. */
    public String service(String scope) {
        return token("order-service", null, List.of(), scope, null);
    }
}
