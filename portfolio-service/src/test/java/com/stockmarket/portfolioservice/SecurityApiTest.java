package com.stockmarket.portfolioservice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Arranque completo (Flyway V1 sobre PostgreSQL real) y escenario "Usuario sin permiso": 401 sin token o con token
 * inválido, 403 en las rutas internas sin el scope de Order.
 */
class SecurityApiTest extends IntegrationTestSupport {

    @Test
    void healthIsPublicAndMigrationsApplied() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        jdbc.queryForObject("SELECT count(*) FROM positions", Long.class);
    }

    @Test
    void withoutTokenIs401() throws Exception {
        mvc.perform(get("/api/v1/portfolio/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void wrongAudienceOrGarbageTokenIs401() throws Exception {
        String wrongAud = tokens.token("local-ana", TestTokens.ANA, List.of("INVERSIONISTA"), null, "other-api");
        mvc.perform(get("/api/v1/portfolio/me").header("Authorization", bearer(wrongAud)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/portfolio/me").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void investorCannotUseInternalRoutes() throws Exception {
        mvc.perform(post("/internal/v1/portfolio/executions").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/internal/v1/other").header("Authorization", bearer(tokens.service("portfolio:write"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void devTokensWorkWithLocalProfile() throws Exception {
        mvc.perform(post("/dev/tokens"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claims.user_id").value(TestTokens.ANA.toString()));
    }
}
