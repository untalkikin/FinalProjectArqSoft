package com.stockmarket.marketservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Permisos (prefijo {@code app.security}).
 *
 * <ul>
 *   <li>{@code rolesClaim}: claim con los roles del usuario (lista JSON o texto separado por comas/espacios).
 *       Cada rol se convierte en la autoridad {@code ROLE_<ROL>}.</li>
 *   <li>{@code adminRole}: rol que permite administrar el simulador (por defecto {@code ADMIN}).</li>
 *   <li>{@code adminScope}: alternativa para tokens de servicio; da el mismo acceso que {@code adminRole}.</li>
 *   <li>{@code eventsScope}: scope necesario para leer el feed interno de eventos.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.security")
public record AuthorizationProperties(@DefaultValue("roles") String rolesClaim,
                                      @DefaultValue("ADMIN") String adminRole,
                                      @DefaultValue("market:admin") String adminScope,
                                      @DefaultValue("market:events:read") String eventsScope) {

    public String adminRoleAuthority() {
        return RolesClaimConverter.ROLE_PREFIX + adminRole.trim().toUpperCase();
    }

    public String adminScopeAuthority() {
        return "SCOPE_" + adminScope;
    }

    public String eventsScopeAuthority() {
        return "SCOPE_" + eventsScope;
    }
}
