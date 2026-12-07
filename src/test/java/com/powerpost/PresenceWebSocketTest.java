package com.powerpost;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.powerpost.support.TestUsers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real server on a random port + real WebSocket clients (plan tasks #13, #19, #22):
 * handshake auth, presence to friends only, multi-tab, realtime friend events.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PresenceWebSocketTest {

    private static final long WAIT_SECONDS = 5;
    private static final long QUIET_MILLIS = 600;

    @LocalServerPort
    int port;
    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    private final StandardWebSocketClient client = new StandardWebSocketClient();
    private final List<WebSocketSession> openSessions = new ArrayList<>();

    String aliceToken;
    String bobToken;
    String carolToken;

    @BeforeEach
    void setUp() throws Exception {
        TestUsers.resetDatabase(jdbc);
        aliceToken = TestUsers.registerAndLogin(mvc, json, "alice").get("accessToken").asText();
        bobToken = TestUsers.registerAndLogin(mvc, json, "bob").get("accessToken").asText();
        carolToken = TestUsers.registerAndLogin(mvc, json, "carol").get("accessToken").asText();
    }

    @AfterEach
    void closeSockets() throws Exception {
        for (WebSocketSession session : openSessions) {
            if (session.isOpen()) {
                session.close();
            }
        }
    }

    @Test
    void handshakeWithoutValidTokenIsRefused() {
        assertThatThrownBy(() -> connect("").session())
                .isInstanceOf(ExecutionException.class);
        assertThatThrownBy(() -> connect("not.a.jwt").session())
                .isInstanceOf(ExecutionException.class);
    }

    @Test
    void presenceReachesFriendsOnlyAndOfflineWaitsForLastTab() throws Exception {
        makeFriends();

        Client bob = connect(bobToken);
        bob.await("presence", d -> d.get("username").asText().equals("alice") && d.get("presence").asText().equals("offline"));
        Client carol = connect(carolToken);       // not a friend of alice

        Client aliceTab1 = connect(aliceToken);
        bob.await("presence", isAlice("online"));
        aliceTab1.await("presence", d -> d.get("username").asText().equals("bob") && d.get("presence").asText().equals("online"));
        mvc.perform(get("/api/v1/friends").header("Authorization", "Bearer " + bobToken))
                .andExpect(jsonPath("$[0].presence").value("online"));

        // Second tab: alice was already online, so nobody is told again.
        Client aliceTab2 = connect(aliceToken);
        aliceTab2.await("presence", d -> d.get("username").asText().equals("bob"));
        bob.assertQuiet("presence", isAlice("online"));

        // Closing one of two tabs keeps alice online.
        aliceTab1.session().close();
        bob.assertQuiet("presence", isAlice("offline"));

        // Closing the last tab makes her offline, with a lastSeen time.
        aliceTab2.session().close();
        JsonNode offline = bob.await("presence", isAlice("offline"));
        assertThat(offline.get("lastSeen").isNull()).isFalse();

        carol.assertQuiet("presence", d -> d.get("username").asText().equals("alice"));
    }

    @Test
    void friendRequestAndAcceptArePushedLive() throws Exception {
        Client alice = connect(aliceToken);
        Client bob = connect(bobToken);

        mvc.perform(post("/api/v1/friends/requests")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "bob"))))
                .andExpect(status().isCreated());
        JsonNode request = bob.await("friend.request", d -> d.get("username").asText().equals("alice"));
        long requestId = request.get("id").asLong();

        mvc.perform(post("/api/v1/friends/requests/{id}/accept", requestId).header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isOk());
        alice.await("friend.accepted", d -> d.get("username").asText().equals("bob"));
        alice.await("presence", d -> d.get("username").asText().equals("bob") && d.get("presence").asText().equals("online"));
        bob.await("presence", isAlice("online"));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/v1/friends/{username}", "alice")
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNoContent());
        alice.await("friend.removed", d -> d.get("username").asText().equals("bob"));
    }

    @Test
    void pingAndUnknownTypes() throws Exception {
        Client alice = connect(aliceToken);

        alice.send("{\"type\":\"ping\"}");
        alice.await("pong", d -> d.has("at"));

        alice.send("{\"type\":\"does.not.exist\",\"data\":{}}");
        alice.await("error", d -> d.get("code").asText().equals("UNSUPPORTED_TYPE"));

        alice.send("this is not json");
        alice.await("error", d -> d.get("code").asText().equals("BAD_FRAME"));
    }

    private void makeFriends() throws Exception {
        String body = mvc.perform(post("/api/v1/friends/requests")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "bob"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = json.readTree(body).get("id").asLong();
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isOk());
    }

    private static Predicate<JsonNode> isAlice(String presence) {
        return d -> d.get("username").asText().equals("alice") && d.get("presence").asText().equals(presence);
    }

    private Client connect(String token) {
        Client c = new Client();
        c.future = client.execute(c, "ws://localhost:{port}/ws?token={token}", port, token);
        return c;
    }

    /** A test WebSocket client that keeps every received frame in a queue. */
    private final class Client extends TextWebSocketHandler {
        private final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        private java.util.concurrent.CompletableFuture<WebSocketSession> future;
        private WebSocketSession session;

        WebSocketSession session() throws Exception {
            if (session == null) {
                session = future.get(WAIT_SECONDS, TimeUnit.SECONDS);
                openSessions.add(session);
            }
            return session;
        }

        @Override
        protected void handleTextMessage(WebSocketSession s, TextMessage message) throws Exception {
            frames.add(json.readTree(message.getPayload()));
        }

        void send(String text) throws Exception {
            session().sendMessage(new TextMessage(text));
        }

        /** Waits for a frame of {@code type} whose data matches; skips other frames. */
        JsonNode await(String type, Predicate<JsonNode> match) throws Exception {
            session();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
            while (System.nanoTime() < deadline) {
                JsonNode frame = frames.poll(100, TimeUnit.MILLISECONDS);
                if (frame != null && frame.get("type").asText().equals(type) && match.test(frame.get("data"))) {
                    return frame.get("data");
                }
            }
            throw new AssertionError("No '" + type + "' frame matching the condition within " + WAIT_SECONDS + " s");
        }

        /** Asserts that no matching frame arrives within a short quiet period. */
        void assertQuiet(String type, Predicate<JsonNode> match) throws Exception {
            session();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(QUIET_MILLIS);
            while (System.nanoTime() < deadline) {
                JsonNode frame = frames.poll(50, TimeUnit.MILLISECONDS);
                if (frame != null && frame.get("type").asText().equals(type) && match.test(frame.get("data"))) {
                    throw new AssertionError("Unexpected '" + type + "' frame: " + frame);
                }
            }
        }
    }
}
