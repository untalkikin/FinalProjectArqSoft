package com.stockmarket.portfolioservice.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/**
 * Autoridades a partir del JWT: los scopes ({@code scope}/{@code scp} -> {@code SCOPE_x}) y los roles del claim
 * configurado ({@code roles} -> {@code ROLE_X}). Acepta el claim como lista JSON o como texto separado por comas o
 * espacios, en mayúsculas o minúsculas, con o sin el prefijo {@code ROLE_}.
 */
public class RolesClaimConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    public static final String ROLE_PREFIX = "ROLE_";

    private final JwtGrantedAuthoritiesConverter scopes = new JwtGrantedAuthoritiesConverter();
    private final String rolesClaim;

    public RolesClaimConverter(String rolesClaim) {
        this.rolesClaim = rolesClaim;
    }

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Set<GrantedAuthority> authorities = new LinkedHashSet<>(scopes.convert(jwt));
        for (String role : roles(jwt.getClaims().get(rolesClaim))) {
            authorities.add(new SimpleGrantedAuthority(ROLE_PREFIX + role));
        }
        return authorities;
    }

    static List<String> roles(Object claim) {
        List<String> raw = new ArrayList<>();
        if (claim instanceof Collection<?> values) {
            values.forEach(v -> raw.add(String.valueOf(v)));
        } else if (claim instanceof String text) {
            raw.addAll(List.of(text.split("[,\\s]+")));
        }
        return raw.stream()
                .map(String::trim)
                .filter(r -> !r.isEmpty())
                .map(String::toUpperCase)
                .map(r -> r.startsWith(ROLE_PREFIX) ? r.substring(ROLE_PREFIX.length()) : r)
                .filter(r -> !r.isEmpty())
                .distinct()
                .toList();
    }
}
