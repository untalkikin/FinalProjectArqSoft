package com.stockmarket.portfolioservice.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Configuración de JWT (sin Docker): las mismas reglas que el User Service. */
class SecurityConfigTest {

    private static final String SECRET = "local-dev-secret-change-me-0123456789abcdef";
    private final IdentityProperties identity = new IdentityProperties("user_id");

    @Test
    void hs256IsRejectedOutsideLocalProfile() {
        JwtProperties props = new JwtProperties(null, SECRET, "iss", List.of("stockmarket"));
        assertThatThrownBy(() -> new SecurityConfig().jwtDecoder(props, identity, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_JWK_SET_URI");
    }

    @Test
    void hs256IsAcceptedWithLocalProfile() {
        JwtProperties props = new JwtProperties(null, SECRET, "iss", List.of("stockmarket"));
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(SecurityConfig.LOCAL_PROFILE);
        assertThat(new SecurityConfig().jwtDecoder(props, identity, env)).isNotNull();
    }

    @Test
    void issuerAndAudienceAreMandatory() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(SecurityConfig.LOCAL_PROFILE);
        assertThatThrownBy(() -> new SecurityConfig().jwtDecoder(
                new JwtProperties(null, SECRET, "", List.of("stockmarket")), identity, env))
                .hasMessageContaining("JWT_ISSUER");
        assertThatThrownBy(() -> new SecurityConfig().jwtDecoder(
                new JwtProperties(null, SECRET, "iss", List.of()), identity, env))
                .hasMessageContaining("JWT_AUDIENCES");
    }

    @Test
    void shortSecretIsRejected() {
        assertThatThrownBy(() -> SecurityConfig.hmacKey(new JwtProperties(null, "short", "iss", List.of("a"))))
                .hasMessageContaining("32 bytes");
    }
}
