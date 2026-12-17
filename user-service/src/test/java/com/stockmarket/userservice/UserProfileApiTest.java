package com.stockmarket.userservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** GET /api/v1/users/me en modo integración (JWKS/RS256, sub externo + vinculación). */
class UserProfileApiTest extends IntegrationTestSupport {

    private static final UUID USER_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
    private static final String SUBJECT = "auth|ana-123";

    @BeforeEach
    void seedProfileAndIdentity() {
        jdbc.update("INSERT INTO user_profiles (user_id, display_name) VALUES (?, ?)", USER_ID, "Ana");
        jdbc.update("INSERT INTO user_identities (issuer, subject, user_id) VALUES (?, ?, ?)",
                TestJwks.ISSUER, SUBJECT, USER_ID);
    }

    private ResultActions getMe(String token) throws Exception {
        return mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token));
    }

    @Test
    void schemaMigrationsV1ToV3AreApplied() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3");
    }

    @Test
    void validJwtReturnsOwnProfile() throws Exception {
        getMe(TestJwks.userToken(SUBJECT))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.displayName").value("Ana"))
                .andExpect(jsonPath("$.createdAt").value(notNullValue()))
                .andExpect(jsonPath("$.updatedAt").value(notNullValue()));
    }

    @Test
    void validJwtWithMatchingUserIdClaimReturnsProfile() throws Exception {
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).claim("user_id", USER_ID.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(USER_ID.toString()));
    }

    @Test
    void userIdClaimThatDoesNotMatchLinkIsRejected() throws Exception {
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).claim("user_id", UUID.randomUUID().toString())))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")))
                .andExpect(jsonPath("$.code").value("IDENTITY_MISMATCH"));
    }

    @Test
    void userIdClaimThatIsNotUuidIsRejected() throws Exception {
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).claim("user_id", "ana")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void wrongAudienceIsRejected() throws Exception {
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).audience(List.of("portfolio-api"))))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void anyConfiguredAudienceIsAccepted() throws Exception {
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).audience(List.of("other-api"))))
                .andExpect(status().isOk());
    }

    @Test
    void wrongIssuerIsRejected() throws Exception {
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).issuer("https://evil.invalid")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        getMe(TestJwks.sign(TestJwks.claims(SUBJECT).issuedAt(past.minusSeconds(60)).expiresAt(past)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("expired")));
    }

    @Test
    void signatureFromUnpublishedKeyIsRejected() throws Exception {
        getMe(TestJwks.sign(TestJwks.ROGUE_KEY, TestJwks.claims(SUBJECT)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void hs256TokenIsRejectedInIntegrationMode() throws Exception {
        getMe(TestJwks.signHs256("local-dev-secret-change-me-0123456789abcdef", TestJwks.claims(SUBJECT)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("Bearer")))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void validIdentityWithoutProfileReturns404() throws Exception {
        getMe(TestJwks.userToken("auth|nobody"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("USER_PROFILE_NOT_FOUND"))
                .andExpect(jsonPath("$.instance").value("/api/v1/users/me"));
    }

    @Test
    void sameSubjectFromAnotherIssuerIsNotLinked() throws Exception {
        // La vinculación es por (iss, sub): el mismo sub con otro emisor no resuelve al usuario.
        jdbc.update("UPDATE user_identities SET issuer = 'https://previous-issuer.invalid'");
        getMe(TestJwks.userToken(SUBJECT)).andExpect(status().isNotFound());
    }

    @Test
    void healthIsPublicAndDevTokensDoNotExistOutsideLocal() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(post("/dev/tokens")).andExpect(status().isNotFound());
    }
}
