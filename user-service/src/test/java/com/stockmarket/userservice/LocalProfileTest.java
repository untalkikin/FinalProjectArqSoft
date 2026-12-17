package com.stockmarket.userservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.userservice.dev.LocalSeedData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Flujo local documentado en el README: datos semilla, /dev/tokens (HS256) y aprovisionamiento. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(PostgresTestcontainersConfig.class)
class LocalProfileTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LocalSeedData seed;

    private String devToken(String query) throws Exception {
        String body = mvc.perform(post("/dev/tokens" + query)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("access_token").asText();
    }

    @Test
    void seedUserGetsSeedProfile() throws Exception {
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + devToken("")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("11111111-1111-4111-8111-111111111111"))
                .andExpect(jsonPath("$.displayName").value("[PRUEBA] Ana Inversionista"));
    }

    @Test
    void seedIsIdempotent() throws Exception {
        long profiles = jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class);
        long links = jdbc.queryForObject("SELECT count(*) FROM user_identities", Long.class);
        seed.run(new DefaultApplicationArguments());
        seed.run(new DefaultApplicationArguments());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Long.class)).isEqualTo(profiles);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities", Long.class)).isEqualTo(links);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version IS NULL",
                Long.class)).as("los datos locales no pasan por Flyway").isZero();
    }

    @Test
    void unknownIdentityReturns404AndWrongAudienceReturns401() throws Exception {
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + devToken("?sub=local-nobody")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_PROFILE_NOT_FOUND"));
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + devToken("?aud=portfolio-api")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void localProvisioningFlow() throws Exception {
        String body = "{\"issuer\":\"stockmarket-local\",\"subject\":\"local-carla\",\"displayName\":\"Carla\"}";
        mvc.perform(put("/internal/v1/users/by-identity").header("Authorization", "Bearer " + devToken(""))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        String service = devToken("?sub=registration-service&scope=users:provision");
        String userId = mapper.readTree(mvc.perform(put("/internal/v1/users/by-identity")
                        .header("Authorization", "Bearer " + service)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .get("userId").asText();

        mvc.perform(get("/api/v1/users/me").header("Authorization",
                        "Bearer " + devToken("?sub=local-carla&userId=" + userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId));
    }

    private String login(String email, String password) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("access_token").asText();
    }

    /** Guion de la demostración (README, "Demostración con Yaak") con los usuarios semilla y HS256. */
    @Test
    void demoScriptWithSeedUsers() throws Exception {
        String ana = login("ana@stockmarket.local", "Ana12345");
        String admin = login("admin@stockmarket.local", "Admin12345");

        // Login con sub = el de /dev/tokens: el mismo token sirve para /me y para Market, Order, Wallet y Analytics.
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + ana))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("11111111-1111-4111-8111-111111111111"));
        mvc.perform(get("/api/v1/users/22222222-2222-4222-8222-222222222222").header("Authorization", "Bearer " + ana))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + ana))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/admin/users").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/22222222-2222-4222-8222-222222222222").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("bruno@stockmarket.local"));
        // Contraseña incorrecta -> 401 sin emitir token.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ana@stockmarket.local\",\"password\":\"incorrecta1\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk()).andExpect(jsonPath("$.keys").isEmpty());
    }
}
