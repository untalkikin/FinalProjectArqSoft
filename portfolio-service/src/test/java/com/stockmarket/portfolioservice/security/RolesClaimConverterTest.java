package com.stockmarket.portfolioservice.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class RolesClaimConverterTest {

    private static Jwt jwt(Object roles, String scope) {
        Jwt.Builder b = Jwt.withTokenValue("t").header("alg", "none").subject("s");
        if (roles != null) {
            b.claim("roles", roles);
        }
        if (scope != null) {
            b.claim("scope", scope);
        }
        return b.build();
    }

    private static List<String> authorities(Jwt jwt) {
        return new RolesClaimConverter("roles").convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();
    }

    @Test
    void listOfRolesAndScopes() {
        assertThat(authorities(jwt(List.of("admin", "ROLE_INVERSIONISTA"), "market:events:read")))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_INVERSIONISTA", "SCOPE_market:events:read");
    }

    @Test
    void rolesAsText() {
        assertThat(RolesClaimConverter.roles("ADMIN, inversionista  ADMIN")).containsExactly("ADMIN", "INVERSIONISTA");
    }

    @Test
    void missingOrEmptyRoles() {
        assertThat(authorities(jwt(null, null))).isEmpty();
        assertThat(RolesClaimConverter.roles(" , ")).isEmpty();
        assertThat(RolesClaimConverter.roles(42)).isEmpty();
    }
}
