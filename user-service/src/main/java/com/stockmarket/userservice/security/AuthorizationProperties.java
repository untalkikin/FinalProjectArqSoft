package com.stockmarket.userservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Permisos (prefijo {@code app.security}).
 *
 * <ul>
 *   <li>{@code provisioningScope}: valor que debe aparecer en el claim {@code scope}/{@code scp} del token de servicio
 *       para llamar a la ruta interna de aprovisionamiento.</li>
 *   <li>{@code rolesClaim}: claim con los roles del usuario ({@code ADMIN}, {@code INVERSIONISTA}). Es el mismo nombre
 *       que usan Market y Wallet ({@code ROLES_CLAIM}).</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.security")
public record AuthorizationProperties(@DefaultValue("users:provision") String provisioningScope,
                                      @DefaultValue("roles") String rolesClaim) {

    public static final String ADMIN_ROLE = "ADMIN";

    public String provisioningAuthority() {
        return "SCOPE_" + provisioningScope;
    }
}
