package com.stockmarket.userservice.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stockmarket.userservice.TestSigningKey;
import com.stockmarket.userservice.auth.Role;
import com.stockmarket.userservice.error.ApiException;
import com.stockmarket.userservice.identity.IdentityProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** Emisión y validación de los tokens del login, sin Docker. */
class TokenServiceTest {

    private static final String SECRET = "local-dev-secret-change-me-0123456789abcdef";
    private static final String ISSUER = "stockmarket-local";
    private static final IdentityProperties IDENTITY = new IdentityProperties(false, "user_id");
    private static final AuthorizationProperties AUTHZ = new AuthorizationProperties("users:provision", "roles");
    private static final UUID USER = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final SecurityConfig config = new SecurityConfig();

    private static MockEnvironment env(String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return env;
    }

    private static JwtProperties hs256() {
        return new JwtProperties(null, SECRET, ISSUER, List.of("stockmarket"));
    }

    private static JwtProperties rs256() {
        return new JwtProperties(null, null, ISSUER, List.of("stockmarket"));
    }

    private static TokenProperties rsaKey(String path) {
        return new TokenProperties(path, Duration.ofHours(1));
    }

    @Test
    void localProfileIssuesHs256TokenThatTheSharedSecretValidates() {
        TokenService tokens = new TokenService(hs256(), IDENTITY, AUTHZ, TokenProperties.defaults(), env("local"));
        assertThat(tokens.mode()).isEqualTo(TokenService.Mode.HS256);

        TokenService.IssuedToken issued = tokens.issue(USER, "local-ana", Role.INVERSIONISTA);
        // Mismo decodificador (mismo secreto, iss y aud) que usan Market, Order, Wallet y Analytics en local.
        Jwt jwt = config.jwtDecoder(hs256(), IDENTITY, env("local")).decode(issued.value());

        assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(ISSUER);
        assertThat(jwt.getSubject()).isEqualTo("local-ana");
        assertThat(jwt.getAudience()).containsExactly("stockmarket");
        assertThat(jwt.getClaimAsString("user_id")).isEqualTo(USER.toString());
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("INVERSIONISTA");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofHours(1));
        assertThat(jwt.getId()).isNotBlank();
    }

    @Test
    void signingKeyIssuesRs256TokenValidatedWithThePublicKeyAndPublishesOnlyThePublicPart() {
        TokenProperties keyProps = rsaKey(TestSigningKey.path());
        TokenService tokens = new TokenService(rs256(), IDENTITY, AUTHZ, keyProps, env());
        assertThat(tokens.mode()).isEqualTo(TokenService.Mode.RS256);

        String token = tokens.issue(USER, USER.toString(), Role.ADMIN).value();
        Jwt jwt = config.jwtDecoder(rs256(), keyProps, IDENTITY, env()).decode(token);
        assertThat(jwt.getHeaders()).containsEntry("alg", "RS256").containsKey("kid");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ADMIN");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) tokens.publicJwks().get("keys");
        assertThat(keys).hasSize(1);
        assertThat(keys.get(0)).containsEntry("kty", "RSA").containsEntry("kid", jwt.getHeaders().get("kid"))
                .containsKeys("n", "e").doesNotContainKeys("d", "p", "q");
    }

    @Test
    void tokenFromAnotherKeyIsRejected() {
        TokenProperties trusted = rsaKey(TestSigningKey.path());
        TokenProperties rogue = rsaKey(TestSigningKey.writePem(TestSigningKey.generate(2048)).toString());
        String forged = new TokenService(rs256(), IDENTITY, AUTHZ, rogue, env())
                .issue(USER, USER.toString(), Role.ADMIN).value();

        JwtDecoder decoder = config.jwtDecoder(rs256(), trusted, IDENTITY, env());
        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void tamperedRoleBreaksTheSignature() {
        TokenService tokens = new TokenService(hs256(), IDENTITY, AUTHZ, TokenProperties.defaults(), env("local"));
        String[] parts = tokens.issue(USER, "local-ana", Role.INVERSIONISTA).value().split("\\.");
        String payload = new String(java.util.Base64.getUrlDecoder().decode(parts[1]))
                .replace("INVERSIONISTA", "ADMIN");
        String tampered = parts[0] + "." + java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes()) + "." + parts[2];

        JwtDecoder decoder = config.jwtDecoder(hs256(), IDENTITY, env("local"));
        assertThatThrownBy(() -> decoder.decode(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        TokenService tokens = new TokenService(hs256(), IDENTITY, AUTHZ, TokenProperties.defaults(), env("local"),
                twoHoursAgo);
        String expired = tokens.issue(USER, "local-ana", Role.INVERSIONISTA).value();

        JwtDecoder decoder = config.jwtDecoder(hs256(), IDENTITY, env("local"));
        assertThatThrownBy(() -> decoder.decode(expired)).isInstanceOf(JwtException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void withoutSigningKeyOutsideLocalTheLoginIsUnavailable() {
        TokenService tokens = new TokenService(hs256(), IDENTITY, AUTHZ, TokenProperties.defaults(), env());
        assertThat(tokens.mode()).isEqualTo(TokenService.Mode.DISABLED);
        assertThatThrownBy(() -> tokens.issue(USER, "x", Role.INVERSIONISTA))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getCode()).isEqualTo("TOKEN_ISSUER_NOT_CONFIGURED");
                });
        assertThat((List<?>) tokens.publicJwks().get("keys")).isEmpty();
    }

    @Test
    void ownSigningKeyAndExternalJwksCannotBeCombined() {
        JwtProperties props = new JwtProperties("https://auth.example.invalid/jwks.json", null, ISSUER,
                List.of("stockmarket"));
        assertThatThrownBy(() -> config.jwtDecoder(props, rsaKey(TestSigningKey.path()), IDENTITY, env()))
                .hasMessageContaining("no ambos");
    }

    @Test
    void invalidOrWeakKeysAreRefused() {
        assertThatThrownBy(() -> RsaKeys.parse("not a key")).hasMessageContaining("PKCS#8");
        assertThatThrownBy(() -> RsaKeys.parse(TestSigningKey.pem(TestSigningKey.generate(1024))))
                .hasMessageContaining("2048");
        assertThatThrownBy(() -> new TokenProperties(null, Duration.ofDays(2))).hasMessageContaining("24 h");
    }
}
