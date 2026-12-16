package com.stockmarket.analyticsservice;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Emisor de pruebas (igual que en user-service): firma RS256 y publica su JWKS por HTTP. El servicio lo consume
 * como consumiría al emisor real (JWT_JWK_SET_URI).
 */
public final class TestJwks {

    public static final String ISSUER = "https://auth.test.invalid";
    public static final String AUDIENCE = "stockmarket";
    public static final String EVENTS_SCOPE = "events:publish";

    static final RSAKey KEY = generate("test-key");

    private static HttpServer server;

    private TestJwks() {
    }

    public static synchronized String jwkSetUri() {
        if (server == null) {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/jwks.json", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
        }
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks.json";
    }

    public static JwtClaimsSet.Builder claims(String sub) {
        Instant now = Instant.now();
        return JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(sub)
                .audience(List.of(AUDIENCE))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(300));
    }

    public static String sign(JwtClaimsSet.Builder claims) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(KEY)));
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).keyId(KEY.getKeyID()).build(), claims.build())).getTokenValue();
    }

    /** Usuario final con el claim user_id del contrato de identidad. */
    public static String userToken(UUID userId) {
        return sign(claims("auth|" + userId).claim("user_id", userId.toString()));
    }

    /** Token de servicio de Order/Market con permiso para publicar eventos. */
    public static String serviceToken() {
        return sign(claims("order-service").claim("scope", EVENTS_SCOPE));
    }

    private static RSAKey generate(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
