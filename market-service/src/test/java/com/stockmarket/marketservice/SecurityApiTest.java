package com.stockmarket.marketservice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Escenario "Usuario sin permiso": 401 sin token o token inválido, 403 sin el rol/scope requerido. */
class SecurityApiTest extends IntegrationTestSupport {

    @Test
    void withoutTokenIs401() throws Exception {
        mvc.perform(get("/api/v1/market/quotes/AAPL"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void wrongAudienceOrGarbageTokenIs401() throws Exception {
        String wrongAud = tokens.token("local-ana", TestTokens.ANA, List.of("INVERSIONISTA"), null, "portfolio-api");
        mvc.perform(get("/api/v1/market/quotes/AAPL").header("Authorization", bearer(wrongAud)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/market/quotes/AAPL").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void investorCannotUseAdminEndpoints() throws Exception {
        mvc.perform(post("/api/v1/market/admin/simulator/tick").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/v1/market/admin/simulator").header("Authorization", bearer(tokens.ana())))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminRoleOrAdminScopeCanUseAdminEndpoints() throws Exception {
        mvc.perform(get("/api/v1/market/admin/simulator").header("Authorization", bearer(tokens.admin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduled").value(false));
        mvc.perform(get("/api/v1/market/admin/simulator")
                        .header("Authorization", bearer(tokens.service("market:admin"))))
                .andExpect(status().isOk());
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
