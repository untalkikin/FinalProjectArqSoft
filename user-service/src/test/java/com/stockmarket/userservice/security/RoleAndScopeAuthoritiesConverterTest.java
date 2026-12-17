package com.stockmarket.userservice.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Roles y scopes del JWT → permisos de Spring Security, sin Docker. */
class RoleAndScopeAuthoritiesConverterTest {

    private final RoleAndScopeAuthoritiesConverter converter = new RoleAndScopeAuthoritiesConverter("roles");

    private static Jwt.Builder jwt() {
        return Jwt.withTokenValue("t").header("alg", "none").subject("s")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
    }

    private List<String> authorities(Jwt jwt) {
        return converter.convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();
    }

    @Test
    void rolesListBecomesRoleAuthorities() {
        assertThat(authorities(jwt().claim("roles", List.of("ADMIN", "inversionista")).build()))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_INVERSIONISTA");
    }

    @Test
    void rolesAsCommaSeparatedTextAreAccepted() {
        assertThat(authorities(jwt().claim("roles", "ADMIN, INVERSIONISTA").build()))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_INVERSIONISTA");
    }

    @Test
    void scopesOfServiceTokensAreKept() {
        assertThat(authorities(jwt().claim("scope", "users:provision").build()))
                .containsExactly("SCOPE_users:provision");
    }

    @Test
    void tokenWithoutRolesOrScopesHasNoAuthorities() {
        assertThat(authorities(jwt().build())).isEmpty();
    }
}
