package com.stockmarket.userservice.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/**
 * Permisos de un JWT: los scopes de siempre ({@code scope}/{@code scp} → {@code SCOPE_x}, tokens de servicio) más los
 * roles del claim configurado ({@code roles} → {@code ROLE_ADMIN}, {@code ROLE_INVERSIONISTA}). El claim puede ser una
 * lista JSON o un texto separado por comas o espacios, igual que en Market y Wallet.
 */
public class RoleAndScopeAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private final JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();
    private final String rolesClaim;

    public RoleAndScopeAuthoritiesConverter(String rolesClaim) {
        this.rolesClaim = rolesClaim;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Set<GrantedAuthority> authorities = new LinkedHashSet<>(scopes.convert(jwt));
        for (String role : roles(jwt.getClaims().get(rolesClaim))) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
        }
        return authorities;
    }

    private static List<String> roles(Object claim) {
        List<String> raw = new ArrayList<>();
        if (claim instanceof Collection<?> values) {
            values.forEach(v -> raw.add(String.valueOf(v)));
        } else if (claim instanceof String text) {
            raw.addAll(List.of(text.split("[,\\s]+")));
        }
        return raw.stream()
                .map(r -> r.trim().toUpperCase(Locale.ROOT))
                .filter(r -> !r.isEmpty())
                .toList();
    }
}
