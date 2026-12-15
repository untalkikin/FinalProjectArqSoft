package com.stockmarket.orderservice;

import static org.assertj.core.api.Assertions.*;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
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
                        DemoTradingGateway.ANA.toString()))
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
                DemoTradingGateway.ANA.toString()),
            token(
                "stockmarket-local",
                "other",
                Instant.now().plusSeconds(60),
                DemoTradingGateway.ANA.toString()),
            token(
                "stockmarket-local",
                "stockmarket",
                Instant.now().minusSeconds(120),
                DemoTradingGateway.ANA.toString()),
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
  void nonLocalTradingAdapterFailsClosed() {
    assertThatThrownBy(() -> new UnavailableTradingGateway().reserve(null))
        .isInstanceOf(ApiException.class)
        .extracting("code")
        .isEqualTo("TRADING_DEPENDENCY_UNAVAILABLE");
  }
}
