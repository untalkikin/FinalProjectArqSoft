package com.stockmarket.analyticsservice.security;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Validación de JWT (configuración externa, prefijo {@code app.security.jwt}).
 *
 * <ul>
 *   <li>{@code jwkSetUri}: URL JWKS del emisor. Modo de integración (RS256).</li>
 *   <li>{@code secret}: secreto HS256. Solo se acepta con el perfil {@code local}.</li>
 *   <li>{@code issuer}: valor exacto esperado en {@code iss}. Obligatorio.</li>
 *   <li>{@code audiences}: el claim {@code aud} debe contener al menos uno. Obligatorio.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.security.jwt")
public record JwtProperties(String jwkSetUri, String secret, String issuer, List<String> audiences) {

    public JwtProperties {
        audiences = audiences == null ? List.of()
                : audiences.stream().filter(StringUtils::hasText).map(String::trim).toList();
    }

    public boolean usesJwkSet() {
        return StringUtils.hasText(jwkSetUri);
    }
}
