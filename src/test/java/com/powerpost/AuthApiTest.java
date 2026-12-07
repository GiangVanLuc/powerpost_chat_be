package com.powerpost;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.powerpost.support.TestUsers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static com.powerpost.support.TestUsers.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Register / login / JWT / refresh / logout / profile (plan task #22, "Security / auth"). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void cleanDatabase() {
        TestUsers.resetDatabase(jdbc);
    }

    @Test
    void registerReturnsUserWithoutPassword() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "username", "giang", "email", "Giang@Example.com",
                                "password", "Secret123", "displayName", "Giang"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("giang"))
                .andExpect(jsonPath("$.email").value("giang@example.com"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void duplicateUsernameAndEmailAreRejected() throws Exception {
        TestUsers.registerAndLogin(mvc, json, "giang");

        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "username", "giang", "email", "other@example.com",
                                "password", "Secret123", "displayName", "Other"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("USERNAME_EXISTS"));

        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "username", "other", "email", "giang@example.com",
                                "password", "Secret123", "displayName", "Other"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_EXISTS"));
    }

    @Test
    void invalidRegisterBodyGivesFieldErrors() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "username", "A", "email", "not-an-email",
                                "password", "short", "displayName", ""))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.details").isNotEmpty());
    }

    @Test
    void loginWorksWithUsernameOrEmailAndRejectsWrongPassword() throws Exception {
        TestUsers.registerAndLogin(mvc, json, "giang");
        TestUsers.login(mvc, json, "giang@example.com");

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", "giang", "password", "WrongPass1"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_FAILED"));
    }

    @Test
    void protectedEndpointNeedsValidToken() throws Exception {
        JsonNode session = TestUsers.registerAndLogin(mvc, json, "giang");

        mvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized());

        // Same token with one character of the signature changed.
        String token = session.get("accessToken").asText();
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("A") ? "BB" : "AA");
        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/v1/users/me").header("Authorization", bearer(session)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("giang"));
    }

    @Test
    void refreshRotatesTokenAndOldOneStopsWorking() throws Exception {
        JsonNode session = TestUsers.registerAndLogin(mvc, json, "giang");
        String oldRefresh = session.get("refreshToken").asText();

        String body = json.writeValueAsString(Map.of("refreshToken", oldRefresh));
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());

        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void logoutRevokesRefreshToken() throws Exception {
        JsonNode session = TestUsers.registerAndLogin(mvc, json, "giang");
        String body = json.writeValueAsString(Map.of("refreshToken", session.get("refreshToken").asText()));

        mvc.perform(post("/api/v1/auth/logout").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void lockedAccountCannotLogIn() throws Exception {
        TestUsers.registerAndLogin(mvc, json, "giang");
        jdbc.update("UPDATE users SET account_status = 'LOCKED' WHERE username = 'giang'");

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", "giang", "password", TestUsers.PASSWORD))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
    }

    @Test
    void profileCanBeUpdated() throws Exception {
        JsonNode session = TestUsers.registerAndLogin(mvc, json, "giang");

        mvc.perform(patch("/api/v1/users/me")
                        .header("Authorization", bearer(session))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("displayName", "  Giang V  ", "bio", "Hello"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Giang V"))
                .andExpect(jsonPath("$.bio").value("Hello"));

        mvc.perform(patch("/api/v1/users/me")
                        .header("Authorization", bearer(session))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("avatarUrl", "javascript:alert(1)"))))
                .andExpect(status().isBadRequest());
    }
}
