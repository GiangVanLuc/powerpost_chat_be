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
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;

import static com.powerpost.support.TestUsers.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Search, friend requests, accept/reject, list, unfriend and who may do what (plan task #22). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FriendApiTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    String alice;
    String bob;
    String carol;

    @BeforeEach
    void setUp() throws Exception {
        TestUsers.resetDatabase(jdbc);
        alice = bearer(TestUsers.registerAndLogin(mvc, json, "alice"));
        bob = bearer(TestUsers.registerAndLogin(mvc, json, "bob"));
        carol = bearer(TestUsers.registerAndLogin(mvc, json, "carol"));
    }

    @Test
    void fullFlowRequestAcceptListUnfriend() throws Exception {
        long requestId = sendRequest(alice, "bob")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.username").value("bob"))
                .andExpect(jsonPath("$.user.email").doesNotExist())
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andReturnId();

        mvc.perform(get("/api/v1/friends/requests").header("Authorization", bob))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incoming", hasSize(1)))
                .andExpect(jsonPath("$.incoming[0].id").value(requestId))
                .andExpect(jsonPath("$.incoming[0].user.username").value("alice"))
                .andExpect(jsonPath("$.outgoing", hasSize(0)));
        mvc.perform(get("/api/v1/friends/requests/outgoing").header("Authorization", alice))
                .andExpect(jsonPath("$", hasSize(1)));

        mvc.perform(post("/api/v1/friends/requests/{id}/accept", requestId).header("Authorization", bob))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("alice"));

        mvc.perform(get("/api/v1/friends").header("Authorization", alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].username").value("bob"))
                .andExpect(jsonPath("$[0].presence").value("offline"));
        mvc.perform(get("/api/v1/friends").header("Authorization", bob))
                .andExpect(jsonPath("$[0].username").value("alice"));
        mvc.perform(get("/api/v1/friends/requests").header("Authorization", bob))
                .andExpect(jsonPath("$.incoming", hasSize(0)));

        mvc.perform(delete("/api/v1/friends/{username}", "bob").header("Authorization", alice))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/friends").header("Authorization", bob))
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(delete("/api/v1/friends/{username}", "bob").header("Authorization", alice))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FRIEND_NOT_FOUND"));
    }

    @Test
    void businessRulesOnSending() throws Exception {
        sendRequest(alice, "alice").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SELF_REQUEST"));
        sendRequest(alice, "nobody").andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));

        sendRequest(alice, "@Bob").andExpect(status().isCreated());     // "@" and case are ignored
        sendRequest(alice, "bob").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_EXISTS"));
        // Bob asking back hits the same canonical row instead of creating a second one.
        sendRequest(bob, "alice").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_EXISTS"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM friendships", Integer.class)).isEqualTo(1);

        mvc.perform(post("/api/v1/friends/requests").header("Authorization", alice)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void alreadyFriendsCannotRequestAgain() throws Exception {
        long id = sendRequest(alice, "bob").andReturnId();
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", bob)).andExpect(status().isOk());

        sendRequest(bob, "alice").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALREADY_FRIENDS"));
    }

    @Test
    void onlyTheReceiverCanAnswerARequest() throws Exception {
        long id = sendRequest(alice, "bob").andReturnId();

        // The sender cannot accept their own request, and a third user cannot touch it.
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", alice))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REQUEST_NOT_FOUND"));
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", carol))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/friends/requests/{id}/reject", id).header("Authorization", carol))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", 999_999).header("Authorization", bob))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", "abc").header("Authorization", bob))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectedRequestCanBeSentAgain() throws Exception {
        long id = sendRequest(alice, "bob").andReturnId();
        mvc.perform(post("/api/v1/friends/requests/{id}/reject", id).header("Authorization", bob))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/friends/requests").header("Authorization", alice))
                .andExpect(jsonPath("$.outgoing", hasSize(0)));
        // Answering twice is not possible.
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", bob))
                .andExpect(status().isNotFound());

        // Either side may ask again; the same row is reused.
        long again = sendRequest(bob, "alice").andExpect(status().isCreated()).andReturnId();
        assertThat(again).isEqualTo(id);
        mvc.perform(get("/api/v1/friends/requests").header("Authorization", alice))
                .andExpect(jsonPath("$.incoming[0].user.username").value("bob"));
    }

    @Test
    void searchLabelsRelationshipsAndHidesStrangerPresence() throws Exception {
        long id = sendRequest(alice, "bob").andReturnId();
        sendRequest(carol, "alice").andExpect(status().isCreated());

        mvc.perform(get("/api/v1/users/search").param("q", "user").header("Authorization", alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))                       // never includes yourself
                .andExpect(jsonPath("$[0].username").value("bob"))
                .andExpect(jsonPath("$[0].relationship").value("pending"))
                .andExpect(jsonPath("$[0].presence").doesNotExist())
                .andExpect(jsonPath("$[1].username").value("carol"))
                .andExpect(jsonPath("$[1].relationship").value("incoming"));

        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", bob)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/search").param("q", "@BO").header("Authorization", alice))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].relationship").value("friends"))
                .andExpect(jsonPath("$[0].presence").value("offline"));

        // "_" and "%" are literal characters, not LIKE wildcards.
        mvc.perform(get("/api/v1/users/search").param("q", "%").header("Authorization", alice))
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/users/search").param("q", "  ").header("Authorization", alice))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void friendEndpointsNeedLogin() throws Exception {
        mvc.perform(get("/api/v1/friends")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/search").param("q", "bob")).andExpect(status().isUnauthorized());
    }

    private RequestResult sendRequest(String token, String username) throws Exception {
        return new RequestResult(mvc.perform(post("/api/v1/friends/requests")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", username)))));
    }

    /** Small wrapper so a test can both assert on the response and read the new request id. */
    private final class RequestResult {
        private final ResultActions actions;

        RequestResult(ResultActions actions) {
            this.actions = actions;
        }

        RequestResult andExpect(org.springframework.test.web.servlet.ResultMatcher matcher) throws Exception {
            actions.andExpect(matcher);
            return this;
        }

        long andReturnId() throws Exception {
            JsonNode body = json.readTree(actions.andReturn().getResponse().getContentAsString());
            return body.get("id").asLong();
        }
    }
}
