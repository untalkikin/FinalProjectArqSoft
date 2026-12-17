package com.stockmarket.userservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stockmarket.userservice.auth.AdminBootstrap;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Estudiante 1 · Seguridad básica, en modo integración: el User Service es el emisor (RS256 con
 * JWT_SIGNING_KEY_PATH), PostgreSQL real y un administrador inicial por ADMIN_EMAIL / ADMIN_PASSWORD.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainersConfig.class)
class AuthApiTest {

    static final String ISSUER = "https://users.test.invalid";
    static final String ADMIN_EMAIL = "root@test.invalid";
    static final String ADMIN_PASSWORD = "RootPass123";

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("app.security.token.signing-key-path", TestSigningKey::path);
        registry.add("app.security.jwt.issuer", () -> ISSUER);
        registry.add("app.security.jwt.audiences", () -> "stockmarket");
        registry.add("app.auth.bootstrap-admin.email", () -> ADMIN_EMAIL);
        registry.add("app.auth.bootstrap-admin.password", () -> ADMIN_PASSWORD);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    AdminBootstrap bootstrap;

    @BeforeEach
    void resetDatabase() {
        jdbc.update("DELETE FROM user_identities");
        jdbc.update("DELETE FROM user_profiles"); // borra en cascada user_credentials
        bootstrap.run(new DefaultApplicationArguments());
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions register(String email, String password, String displayName) throws Exception {
        return mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                        "email", email, "password", password, "displayName", displayName))));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private String token(String email, String password) throws Exception {
        return json(login(email, password).andExpect(status().isOk())).get("access_token").asText();
    }

    private UUID registerUser(String email) throws Exception {
        return UUID.fromString(json(register(email, "Secret123", "Usuario " + email)
                .andExpect(status().isCreated())).get("userId").asText());
    }

    private ResultActions getWith(String path, String token) throws Exception {
        return mvc.perform(get(path).header("Authorization", "Bearer " + token));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private JsonNode payload(String token) throws Exception {
        return mapper.readTree(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ registro e inicio de sesión

    @Test
    void registerLoginAndReadOwnData() throws Exception {
        JsonNode account = json(register("  Ana@Test.Invalid ", "Secret123", "Ana")
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("/api/v1/users/")))
                .andExpect(jsonPath("$.email").value("ana@test.invalid"))
                .andExpect(jsonPath("$.role").value("INVERSIONISTA"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist()));
        String userId = account.get("userId").asText();

        JsonNode login = json(login("ana@test.invalid", "Secret123")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.expires_in").value(3600))
                .andExpect(jsonPath("$.userId").value(userId))
                .andExpect(jsonPath("$.role").value("INVERSIONISTA")));
        String token = login.get("access_token").asText();

        JsonNode claims = payload(token);
        assertThat(claims.get("iss").asText()).isEqualTo(ISSUER);
        assertThat(claims.get("sub").asText()).isEqualTo(userId);
        assertThat(claims.get("user_id").asText()).isEqualTo(userId);
        assertThat(claims.get("roles").get(0).asText()).isEqualTo("INVERSIONISTA");

        getWith("/api/v1/users/me", token).andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId)).andExpect(jsonPath("$.displayName").value("Ana"));
        getWith("/api/v1/users/" + userId, token).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ana@test.invalid"));

        String hash = jdbc.queryForObject("SELECT password_hash FROM user_credentials WHERE user_id = ?::uuid",
                String.class, userId);
        assertThat(hash).startsWith("$2").doesNotContain("Secret123");
    }

    @Test
    void duplicateEmailIsRejectedIgnoringCase() throws Exception {
        register("eva@test.invalid", "Secret123", "Eva").andExpect(status().isCreated());
        register("EVA@test.invalid", "Other4567", "Eva 2")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_credentials WHERE email = 'eva@test.invalid'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Integer.class))
                .as("admin inicial + Eva, sin perfil huérfano del intento duplicado").isEqualTo(2);
    }

    @Test
    void invalidRegistrationReturns400AndWritesNothing() throws Exception {
        register("no-es-email", "Secret123", "X").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("email")));
        register("x@test.invalid", "corta1", "X").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("password")));
        register("x@test.invalid", "sinnumeros", "X").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("password")));
        register("x@test.invalid", "Secret123", "   ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("displayName")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_profiles", Integer.class)).isEqualTo(1);
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSame401() throws Exception {
        registerUser("leo@test.invalid");
        JsonNode wrongPassword = json(login("leo@test.invalid", "Incorrecta1").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS")));
        JsonNode unknownEmail = json(login("nadie@test.invalid", "Incorrecta1").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS")));
        assertThat(wrongPassword.get("detail")).isEqualTo(unknownEmail.get("detail"));
    }

    // ------------------------------------------------------------------ 401 / 403

    @Test
    void protectedEndpointsWithoutValidTokenReturn401() throws Exception {
        UUID userId = registerUser("sin-token@test.invalid");
        mvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/users/" + userId)).andExpect(status().isUnauthorized());
        getWith("/api/v1/users/me", "basura").andExpect(status().isUnauthorized());
    }

    @Test
    void forgedExpiredOrTamperedTokensReturn401() throws Exception {
        UUID userId = registerUser("mallory@test.invalid");
        var claims = TestJwks.claims(userId.toString()).issuer(ISSUER).claim("user_id", userId.toString());

        // Firmado con una clave que el User Service no publica.
        getWith("/api/v1/users/me", TestJwks.sign(TestJwks.ROGUE_KEY, claims)).andExpect(status().isUnauthorized());
        // Clave correcta, pero expirado.
        String expired = TestJwks.sign(TestSigningKey.rsaKey(), TestJwks.claims(userId.toString()).issuer(ISSUER)
                .claim("user_id", userId.toString())
                .issuedAt(Instant.now().minusSeconds(7200)).expiresAt(Instant.now().minusSeconds(3600)));
        getWith("/api/v1/users/me", expired).andExpect(status().isUnauthorized());
        // Token válido con el rol cambiado a mano: la firma deja de coincidir.
        String[] parts = token("mallory@test.invalid", "Secret123").split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace("INVERSIONISTA", "ADMIN");
        String tampered = parts[0] + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];
        getWith("/api/v1/admin/users", tampered).andExpect(status().isUnauthorized());
    }

    @Test
    void investorCannotReadAnotherUsersPrivateData() throws Exception {
        registerUser("ana@test.invalid");
        UUID bruno = registerUser("bruno@test.invalid");
        String ana = token("ana@test.invalid", "Secret123");

        getWith("/api/v1/users/" + bruno, ana).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        // Mismo 403 para un ID inexistente: no se revela qué usuarios existen.
        getWith("/api/v1/users/" + UUID.randomUUID(), ana).andExpect(status().isForbidden());
    }

    @Test
    void investorCannotUseAdminEndpoints() throws Exception {
        UUID ana = registerUser("ana@test.invalid");
        String token = token("ana@test.invalid", "Secret123");

        getWith("/api/v1/admin/users", token).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(put("/api/v1/admin/users/" + ana + "/role").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT role FROM user_credentials WHERE user_id = ?", String.class, ana))
                .isEqualTo("INVERSIONISTA");
    }

    // ------------------------------------------------------------------ ADMIN

    @Test
    void adminCanListReadAndChangeRoles() throws Exception {
        UUID ana = registerUser("ana@test.invalid");
        String admin = token(ADMIN_EMAIL, ADMIN_PASSWORD);
        assertThat(payload(admin).get("roles").get(0).asText()).isEqualTo("ADMIN");

        getWith("/api/v1/admin/users", admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.users[*].email", hasItem("ana@test.invalid")))
                .andExpect(jsonPath("$.users[*].email", hasItem(ADMIN_EMAIL)));
        getWith("/api/v1/users/" + ana, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("INVERSIONISTA"));

        mvc.perform(put("/api/v1/admin/users/" + ana + "/role").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));

        // El nuevo rol se refleja en el siguiente inicio de sesión.
        String anaToken = token("ana@test.invalid", "Secret123");
        assertThat(payload(anaToken).get("roles").get(0).asText()).isEqualTo("ADMIN");
        getWith("/api/v1/admin/users", anaToken).andExpect(status().isOk());
    }

    @Test
    void adminRoleRulesAndErrors() throws Exception {
        String admin = token(ADMIN_EMAIL, ADMIN_PASSWORD);
        UUID adminId = UUID.fromString(payload(admin).get("user_id").asText());

        mvc.perform(put("/api/v1/admin/users/" + adminId + "/role").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"INVERSIONISTA\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CANNOT_DEMOTE_SELF"));
        mvc.perform(put("/api/v1/admin/users/" + UUID.randomUUID() + "/role").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        mvc.perform(put("/api/v1/admin/users/" + adminId + "/role").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"SUPERUSER\"}"))
                .andExpect(status().isBadRequest());
        getWith("/api/v1/admin/users?limit=500", admin).andExpect(status().isBadRequest());
    }

    @Test
    void bootstrapAdminIsIdempotent() throws Exception {
        bootstrap.run(new DefaultApplicationArguments());
        bootstrap.run(new DefaultApplicationArguments());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM user_credentials WHERE role = 'ADMIN'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void jwksPublishesOnlyThePublicKey() throws Exception {
        mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].kid").exists())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }
}
