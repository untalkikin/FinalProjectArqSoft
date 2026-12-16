package com.stockmarket.portfolioservice.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Permisos (prefijo {@code app.security}).
 *
 * <ul>
 *   <li>{@code rolesClaim}: claim con los roles del usuario (lista JSON o texto separado por comas/espacios).
 *       Cada rol se convierte en la autoridad {@code ROLE_<ROL>}.</li>
 *   <li>{@code writeScope}: scope del token de servicio de Order para registrar ejecuciones en el portafolio.</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "app.security")
public record AuthorizationProperties(@DefaultValue("roles") String rolesClaim,
                                      @DefaultValue("portfolio:write") String writeScope) {

    public String writeScopeAuthority() {
        return "SCOPE_" + writeScope;
    }
}
