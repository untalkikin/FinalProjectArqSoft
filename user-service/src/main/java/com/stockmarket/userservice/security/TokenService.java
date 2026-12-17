package com.stockmarket.userservice.security;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockmarket.userservice.auth.Role;
import com.stockmarket.userservice.error.ApiException;
import com.stockmarket.userservice.identity.IdentityProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Emite los JWT de acceso del login. Formato compartido con el resto de StockMarket 2.0:
 *
 * <pre>
 * iss = JWT_ISSUER · aud = JWT_AUDIENCES · sub = sujeto vinculado al usuario · user_id = UUID interno
 * roles = ["INVERSIONISTA"] | ["ADMIN"] · iat · exp (JWT_ACCESS_TOKEN_TTL, 1 h por defecto)
 * </pre>
 *
 * Modos (ver {@link TokenProperties}): RS256 con la clave de {@code JWT_SIGNING_KEY_PATH}, HS256 con
 * {@code JWT_SECRET} solo en el perfil {@code local}, o sin emisor (cuando los tokens los emite un servicio de Auth
 * externo publicado en {@code JWT_JWK_SET_URI}); en ese caso el login responde 503.
 */
@Service
public class TokenService {

    public enum Mode { RS256, HS256, DISABLED }

    public record IssuedToken(String value, Instant expiresAt) {
    }

    private final JwtProperties jwt;
    private final IdentityProperties identity;
    private final AuthorizationProperties authz;
    private final TokenProperties tokens;
    private final Clock clock;
    private final Mode mode;
    private final JwtEncoder encoder;
    private final RSAKey rsaKey;

    @Autowired
    public TokenService(JwtProperties jwt, IdentityProperties identity, AuthorizationProperties authz,
                        TokenProperties tokens, Environment env) {
        this(jwt, identity, authz, tokens, env, Clock.systemUTC());
    }

    TokenService(JwtProperties jwt, IdentityProperties identity, AuthorizationProperties authz,
                 TokenProperties tokens, Environment env, Clock clock) {
        this.jwt = jwt;
        this.identity = identity;
        this.authz = authz;
        this.tokens = tokens;
        this.clock = clock;
        if (tokens.usesSigningKey()) {
            this.mode = Mode.RS256;
            this.rsaKey = RsaKeys.load(tokens.signingKeyPath());
            this.encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(rsaKey)));
        } else if (!jwt.usesJwkSet() && StringUtils.hasText(jwt.secret())
                && env.acceptsProfiles(Profiles.of(SecurityConfig.LOCAL_PROFILE))) {
            this.mode = Mode.HS256;
            this.rsaKey = null;
            this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SecurityConfig.hmacKey(jwt)));
        } else {
            this.mode = Mode.DISABLED;
            this.rsaKey = null;
            this.encoder = null;
        }
    }

    public Mode mode() {
        return mode;
    }

    /** Falla con 503 si este despliegue no emite tokens (se usa antes de comprobar la contraseña). */
    public void ensureAvailable() {
        if (mode == Mode.DISABLED) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "TOKEN_ISSUER_NOT_CONFIGURED",
                    "Este despliegue no emite tokens: configure JWT_SIGNING_KEY_PATH o use el perfil local");
        }
    }

    public IssuedToken issue(UUID userId, String subject, Role role) {
        ensureAvailable();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(tokens.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwt.issuer())
                .subject(subject)
                .audience(jwt.audiences())
                .issuedAt(now)
                .notBefore(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim(identity.userIdClaim(), userId.toString())
                .claim(authz.rolesClaim(), List.of(role.name()))
                .build();
        return new IssuedToken(sign(claims), expiresAt);
    }

    /**
     * Token de servicio (flujo OAuth 2.0 <i>client credentials</i>): identifica a un servicio, no a una persona.
     *
     * <pre>
     * sub = client_id = "order-service" · scope = "wallet:write portfolio:write" · sin user_id y sin roles
     * </pre>
     *
     * Al no llevar {@code user_id}, los demás servicios lo rechazan en las rutas de usuario (403/401): con un token de
     * servicio no se puede operar en nombre de nadie. Solo abre las rutas {@code /internal/**} de sus scopes.
     */
    public IssuedToken issueServiceToken(String clientId, List<String> scopes) {
        ensureAvailable();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(tokens.serviceTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwt.issuer())
                .subject(clientId)
                .audience(jwt.audiences())
                .issuedAt(now)
                .notBefore(now)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString())
                .claim("client_id", clientId)
                .claim("scope", String.join(" ", scopes))
                .build();
        return new IssuedToken(sign(claims), expiresAt);
    }

    private String sign(JwtClaimsSet claims) {
        JwsHeader header = mode == Mode.RS256
                ? JwsHeader.with(SignatureAlgorithm.RS256).keyId(rsaKey.getKeyID()).type("JWT").build()
                : JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public long ttlSeconds() {
        return tokens.accessTokenTtl().toSeconds();
    }

    public long serviceTtlSeconds() {
        return tokens.serviceTokenTtl().toSeconds();
    }

    /** JWKS público: la clave RS256 sin su parte privada. Vacío en HS256 (el secreto compartido nunca se publica). */
    public Map<String, Object> publicJwks() {
        return mode == Mode.RS256 ? new JWKSet(rsaKey.toPublicJWK()).toJSONObject() : new JWKSet().toJSONObject();
    }
}
