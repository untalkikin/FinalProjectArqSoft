package com.stockmarket.userservice.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * Emisión de tokens (prefijo {@code app.security.token}).
 *
 * <ul>
 *   <li>{@code signingKeyPath}: archivo PEM (PKCS#8) con la clave privada RSA. Si se indica, el User Service es el
 *       emisor: firma RS256, valida sus propios tokens con la clave pública y la publica en
 *       {@code /.well-known/jwks.json}. Es incompatible con {@code JWT_JWK_SET_URI} (emisor externo).</li>
 *   <li>Sin clave RSA y con el perfil {@code local}, firma HS256 con {@code JWT_SECRET}, el secreto que ya comparten
 *       Market, Order, Wallet y Analytics en local.</li>
 *   <li>{@code accessTokenTtl}: vigencia del token de usuario (por defecto 1 hora).</li>
 *   <li>{@code serviceTokenTtl}: vigencia del token de servicio (por defecto 15 minutos). Es más corta porque da
 *       acceso a rutas internas; los servicios lo renuevan solos antes de que caduque.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.security.token")
public record TokenProperties(String signingKeyPath,
                              @DefaultValue("PT1H") Duration accessTokenTtl,
                              @DefaultValue("PT15M") Duration serviceTokenTtl) {

    @ConstructorBinding
    public TokenProperties {
        if (accessTokenTtl == null) {
            accessTokenTtl = Duration.ofHours(1);
        }
        if (serviceTokenTtl == null) {
            serviceTokenTtl = Duration.ofMinutes(15);
        }
        requireRange("JWT_ACCESS_TOKEN_TTL", accessTokenTtl);
        requireRange("JWT_SERVICE_TOKEN_TTL", serviceTokenTtl);
    }

    /** Con la vigencia por defecto del token de servicio. */
    public TokenProperties(String signingKeyPath, Duration accessTokenTtl) {
        this(signingKeyPath, accessTokenTtl, null);
    }

    /** Sin clave RSA y con las vigencias por defecto. */
    public static TokenProperties defaults() {
        return new TokenProperties(null, Duration.ofHours(1));
    }

    public boolean usesSigningKey() {
        return StringUtils.hasText(signingKeyPath);
    }

    private static void requireRange(String name, Duration ttl) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalStateException(name + " debe estar entre 1 s y 24 h");
        }
    }
}
