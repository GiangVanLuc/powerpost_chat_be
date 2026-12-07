package com.powerpost.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shared helpers for the integration tests: reset tables, register and log in users. */
public final class TestUsers {

    public static final String PASSWORD = "Secret123";

    private TestUsers() {
    }

    /** Empties the tables owned by auth/friends. ON DELETE CASCADE removes rows that point to users. */
    public static void resetDatabase(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM notifications");
        jdbc.update("DELETE FROM call_sessions");
        jdbc.update("DELETE FROM messages");
        jdbc.update("DELETE FROM conversations");
        jdbc.update("DELETE FROM friendships");
        jdbc.update("DELETE FROM refresh_tokens");
        jdbc.update("DELETE FROM users");
    }

    /** Registers {@code username} and logs in; returns the login response (accessToken, refreshToken, user). */
    public static JsonNode registerAndLogin(MockMvc mvc, ObjectMapper json, String username) throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "username", username,
                                "email", username + "@example.com",
                                "password", PASSWORD,
                                "displayName", "User " + username
                        ))))
                .andExpect(status().isCreated());
        return login(mvc, json, username);
    }

    public static JsonNode login(MockMvc mvc, ObjectMapper json, String usernameOrEmail) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("usernameOrEmail", usernameOrEmail, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }

    public static String bearer(JsonNode loginResponse) {
        return "Bearer " + loginResponse.get("accessToken").asText();
    }
}
