package com.stockmarket.orderservice;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"local", "test"})
public class DevController {
  static final UUID ANA = UUID.fromString("11111111-1111-4111-8111-111111111111");
  static final UUID BRUNO = UUID.fromString("22222222-2222-4222-8222-222222222222");
  private final NimbusJwtEncoder encoder;
  private final String issuer, audience, userClaim;

  public DevController(
      @Value("${app.jwt.secret:}") String secret,
      @Value("${app.jwt.issuer}") String issuer,
      @Value("${app.jwt.audiences}") String audience,
      @Value("${app.jwt.user-id-claim:user_id}") String userClaim) {
    this.issuer = issuer;
    this.audience = audience;
    this.userClaim = userClaim;
    this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(SecurityConfig.key(secret)));
  }

  @PostMapping("/dev/tokens")
  Map<String, String> token(
      @RequestParam(defaultValue = "11111111-1111-4111-8111-111111111111") UUID userId,
      @RequestParam(defaultValue = "") String scope) {
    Instant now = Instant.now();
    String subject =
        userId.equals(ANA)
            ? "local-ana"
            : userId.equals(BRUNO) ? "local-bruno" : "local-" + userId;
    var claims =
        JwtClaimsSet.builder()
            .issuer(issuer)
            .subject(subject)
            .audience(List.of(audience.split(",")[0]))
            .issuedAt(now)
            .expiresAt(now.plusSeconds(3600))
            .claim(userClaim, userId.toString())
            .claim("scope", scope)
            .build();
    String token =
        encoder
            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    return Map.of("access_token", token, "token_type", "Bearer");
  }
}
