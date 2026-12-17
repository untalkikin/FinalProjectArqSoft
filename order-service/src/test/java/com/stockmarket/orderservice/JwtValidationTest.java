package com.stockmarket.orderservice;

import static org.assertj.core.api.Assertions.*;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.stockmarket.orderservice.integration.IntegrationProperties;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

class JwtValidationTest {
  static final String SECRET = "local-dev-secret-change-me-0123456789abcdef";
  final SecurityConfig config = new SecurityConfig();

  JwtDecoder decoder() {
    return config.decoder(
        new MockEnvironment().withProperty("spring.profiles.active", "local"),
        "stockmarket-local",
        "stockmarket",
        "",
        SECRET,
        "user_id");
  }

  String token(String issuer, String audience, Instant expiry, String user) {
    var claims =
        JwtClaimsSet.builder()
            .issuer(issuer)
            .subject("external-identity")
            .audience(List.of(audience))
            .issuedAt(Instant.now().minusSeconds(1000))
            .expiresAt(expiry)
            .claim("user_id", user)
            .build();
    var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SecurityConfig.key(SECRET)));
    return encoder
        .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
        .getTokenValue();
  }

  @Test
  void acceptsCompatibleUserServiceLocalToken() {
    assertThat(
            decoder()
                .decode(
                    token(
                        "stockmarket-local",
                        "stockmarket",
                        Instant.now().plusSeconds(60),
                        "11111111-1111-4111-8111-111111111111"))
                .getSubject())
        .isEqualTo("external-identity");
  }

  @Test
  void rejectsWrongIssuerAudienceExpiredTokenAndMalformedUser() {
    for (String token :
        List.of(
            token(
                "other",
                "stockmarket",
                Instant.now().plusSeconds(60),
                "11111111-1111-4111-8111-111111111111"),
            token(
                "stockmarket-local",
                "other",
                Instant.now().plusSeconds(60),
                "11111111-1111-4111-8111-111111111111"),
            token(
                "stockmarket-local",
                "stockmarket",
                Instant.now().minusSeconds(120),
                "11111111-1111-4111-8111-111111111111"),
            token("stockmarket-local", "stockmarket", Instant.now().plusSeconds(60), "not-a-uuid")))
      assertThatThrownBy(() -> decoder().decode(token)).isInstanceOf(JwtException.class);
  }

  @Test
  void refusesSharedSecretOutsideLocal() {
    assertThatThrownBy(
            () ->
                config.decoder(
                    new MockEnvironment(), "issuer", "stockmarket", "", SECRET, "user_id"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void requiresIssuerAndAudience() {
    assertThatThrownBy(
            () ->
                config.decoder(
                    new MockEnvironment(),
                    "",
                    "stockmarket",
                    "https://example.invalid/jwks",
                    "",
                    "user_id"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void withoutIntegrationUrlsOrderRefusesToStart() {
    // Ya no hay simuladores: sin Wallet/Portfolio/Market/User configurados Order no arranca.
    assertThatThrownBy(
            () ->
                new IntegrationProperties(
                    3000,
                    new IntegrationProperties.Auth("", "order-service", ""),
                    new IntegrationProperties.Endpoint(""),
                    new IntegrationProperties.Endpoint(""),
                    new IntegrationProperties.Market("", true, 200)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("USER_SERVICE_URL");
  }
}
