package com.stockmarket.orderservice;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {
  static SecretKey key(String secret) {
    if (secret.getBytes(StandardCharsets.UTF_8).length < 32)
      throw new IllegalStateException("JWT_SECRET necesita al menos 32 bytes (solo local).");
    return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtDecoder decoder(
      Environment env,
      @Value("${app.jwt.issuer}") String issuer,
      @Value("${app.jwt.audiences}") String audiences,
      @Value("${app.jwt.jwk-set-uri:}") String jwks,
      @Value("${app.jwt.secret:}") String secret,
      @Value("${app.jwt.user-id-claim:user_id}") String userClaim) {
    if (issuer.isBlank() || audiences.isBlank())
      throw new IllegalStateException("Configure JWT_ISSUER y JWT_AUDIENCES.");
    NimbusJwtDecoder decoder;
    if (!jwks.isBlank())
      decoder = NimbusJwtDecoder.withJwkSetUri(jwks).jwsAlgorithm(SignatureAlgorithm.RS256).build();
    else if (env.acceptsProfiles(Profiles.of("local", "test")))
      decoder =
          NimbusJwtDecoder.withSecretKey(key(secret)).macAlgorithm(MacAlgorithm.HS256).build();
    else
      throw new IllegalStateException(
          "Configure JWT_JWK_SET_URI; HS256 solo se admite en local/test.");
    Set<String> accepted = new HashSet<>(Arrays.asList(audiences.split(",")));
    OAuth2TokenValidator<Jwt> required =
        jwt -> {
          try {
            if (jwt.getExpiresAt() == null
                || jwt.getSubject() == null
                || jwt.getSubject().isBlank()
                || jwt.getAudience().stream().noneMatch(accepted::contains))
              throw new IllegalArgumentException();
            if (jwt.hasClaim(userClaim)) UUID.fromString(jwt.getClaimAsString(userClaim));
            return OAuth2TokenValidatorResult.success();
          } catch (RuntimeException ex) {
            return OAuth2TokenValidatorResult.failure(
                new OAuth2Error("invalid_token", "Claims requeridos inválidos.", null));
          }
        };
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer), required));
    return decoder;
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http, ObjectMapper mapper, Environment env)
      throws Exception {
    boolean local = env.acceptsProfiles(Profiles.of("local", "test"));
    return http.csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth -> {
              auth.requestMatchers("/actuator/health").permitAll();
              if (local) auth.requestMatchers(HttpMethod.POST, "/dev/tokens").permitAll();
              auth.requestMatchers(HttpMethod.POST, "/internal/v1/quotes")
                  .hasAuthority("SCOPE_market:publish");
              auth.requestMatchers(HttpMethod.GET, "/internal/v1/events")
                  .hasAuthority("SCOPE_orders:events:read");
              auth.requestMatchers("/internal/**").denyAll();
              auth.anyRequest().authenticated();
            })
        .oauth2ResourceServer(
            resource ->
                resource
                    .jwt(jwt -> {})
                    .authenticationEntryPoint(
                        (req, res, ex) -> {
                          res.setStatus(401);
                          res.setHeader("WWW-Authenticate", "Bearer");
                          res.setContentType("application/problem+json");
                          mapper.writeValue(
                              res.getOutputStream(),
                              ApiErrors.problem(
                                  HttpStatus.UNAUTHORIZED,
                                  "UNAUTHENTICATED",
                                  "Se requiere un JWT válido."));
                        })
                    .accessDeniedHandler(
                        (req, res, ex) -> {
                          res.setStatus(403);
                          res.setHeader("WWW-Authenticate", "Bearer error=\"insufficient_scope\"");
                          res.setContentType("application/problem+json");
                          mapper.writeValue(
                              res.getOutputStream(),
                              ApiErrors.problem(
                                  HttpStatus.FORBIDDEN,
                                  "FORBIDDEN",
                                  "El token no tiene el permiso requerido."));
                        }))
        .build();
  }
}
