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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Chat (DEV-2), calls (DEV-3) and notifications end to end over a real server and real WebSockets. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.call.ring-timeout-ms=1500", "app.call.connect-timeout-ms=1500"}
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChatCallWebSocketTest {

    private static final long WAIT_SECONDS = 6;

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

    String alice;
    String bob;
    String carol;

    @BeforeEach
    void setUp() throws Exception {
        TestUsers.resetDatabase(jdbc);
        alice = TestUsers.registerAndLogin(mvc, json, "alice").get("accessToken").asText();
        bob = TestUsers.registerAndLogin(mvc, json, "bob").get("accessToken").asText();
        carol = TestUsers.registerAndLogin(mvc, json, "carol").get("accessToken").asText();
    }

    @AfterEach
    void closeSockets() throws Exception {
        for (WebSocketSession session : openSessions) {
            if (session.isOpen()) {
                session.close();
            }
        }
    }

    // ------------------------------------------------------------------ chat

    @Test
    void messageIsStoredDeliveredReadAndNotDuplicated() throws Exception {
        befriend(alice, bob, "bob");
        Client a = connect(alice);
        Client b = connect(bob);

        a.send("message.send", Map.of("to", "bob", "text", "Xin chào", "clientId", "c-1"));
        JsonNode sent = a.await("message.status", d -> d.get("clientId").asText().equals("c-1") && d.get("status").asText().equals("sent"));
        long id = sent.get("id").asLong();
        JsonNode incoming = b.await("message.new", d -> d.get("text").asText().equals("Xin chào"));
        assertThat(incoming.get("from").asText()).isEqualTo("alice");
        a.await("message.status", d -> d.get("clientId").asText().equals("c-1") && d.get("status").asText().equals("delivered"));

        // The same clientId again (resend after reconnect) must not create a second message.
        a.send("message.send", Map.of("to", "bob", "text", "Xin chào", "clientId", "c-1"));
        JsonNode again = a.await("message.status", d -> d.get("clientId").asText().equals("c-1"));
        assertThat(again.get("id").asLong()).isEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM messages", Integer.class)).isEqualTo(1);

        JsonNode bobConversations = getJson("/api/v1/conversations", bob);
        assertThat(bobConversations.get(0).get("peer").get("username").asText()).isEqualTo("alice");
        assertThat(bobConversations.get(0).get("unread").asInt()).isEqualTo(1);

        b.send("message.read", Map.of("peer", "alice"));
        a.await("message.status", d -> d.get("clientId").asText().equals("c-1") && d.get("status").asText().equals("read"));
        assertThat(getJson("/api/v1/conversations", bob).get(0).get("unread").asInt()).isZero();

        JsonNode history = getJson("/api/v1/conversations/bob/messages?limit=50", alice);
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("status").asText()).isEqualTo("read");
        assertThat(history.get(0).get("clientId").asText()).isEqualTo("c-1");
    }

    @Test
    void offlineRecipientGetsMessageDeliveredOnConnect() throws Exception {
        befriend(alice, bob, "bob");
        Client a = connect(alice);
        a.send("message.send", Map.of("to", "bob", "text", "Bạn ơi", "clientId", "c-2"));
        a.await("message.status", d -> d.get("status").asText().equals("sent"));

        connect(bob).session();
        a.await("message.status", d -> d.get("clientId").asText().equals("c-2") && d.get("status").asText().equals("delivered"));
    }

    @Test
    void strangersCannotMessage() throws Exception {
        Client a = connect(alice);
        a.send("message.send", Map.of("to", "carol", "text", "hi", "clientId", "c-3"));
        a.await("message.status", d -> d.get("status").asText().equals("failed"));
        a.await("error", d -> d.get("code").asText().equals("NOT_FRIENDS"));
    }

    // ------------------------------------------------------------------ calls

    @Test
    void callIsAcceptedSignaledAndEnded() throws Exception {
        befriend(alice, bob, "bob");
        Client a = connect(alice);
        Client b = connect(bob);

        a.send("call.invite", Map.of("to", "bob", "media", "video"));
        String callId = a.await("call.created", d -> true).get("callId").asText();
        b.await("call.incoming", d -> d.get("callId").asText().equals(callId) && d.get("from").asText().equals("alice"));
        a.await("call.ringing", d -> true);

        b.send("call.accept", Map.of("callId", callId));
        a.await("call.accepted", d -> d.get("callId").asText().equals(callId));
        b.await("presence", d -> d.get("username").asText().equals("alice") && d.get("presence").asText().equals("in-call"));

        a.send("rtc.offer", Map.of("callId", callId, "to", "bob", "payload", Map.of("type", "offer", "sdp", "v=0")));
        JsonNode offer = b.await("rtc.offer", d -> d.get("callId").asText().equals(callId));
        assertThat(offer.get("payload").get("sdp").asText()).isEqualTo("v=0");
        b.send("rtc.answer", Map.of("callId", callId, "to", "alice", "payload", Map.of("type", "answer", "sdp", "v=1")));
        a.await("rtc.answer", d -> d.get("payload").get("sdp").asText().equals("v=1"));

        a.send("call.connected", Map.of("callId", callId));
        Thread.sleep(1100);
        a.send("call.end", Map.of("callId", callId));
        b.await("call.ended", d -> d.get("callId").asText().equals(callId));

        JsonNode history = getJson("/api/v1/calls", alice);
        assertThat(history.get(0).get("status").asText()).isEqualTo("completed");
        assertThat(history.get(0).get("direction").asText()).isEqualTo("outgoing");
        assertThat(history.get(0).get("duration").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(getJson("/api/v1/calls", bob).get(0).get("direction").asText()).isEqualTo("incoming");
    }

    @Test
    void unansweredCallBecomesMissedWithNotification() throws Exception {
        befriend(alice, bob, "bob");
        Client a = connect(alice);
        Client b = connect(bob);

        a.send("call.invite", Map.of("to", "bob", "media", "voice"));
        String callId = a.await("call.created", d -> true).get("callId").asText();
        b.await("call.incoming", d -> true);
        a.await("call.missed", d -> d.get("callId").asText().equals(callId));
        b.await("call.missed", d -> d.get("from").asText().equals("alice"));

        assertThat(getJson("/api/v1/calls", bob).get(0).get("status").asText()).isEqualTo("missed");
        JsonNode notifications = getJson("/api/v1/notifications", bob);
        assertThat(notifications.get(0).get("type").asText()).isEqualTo("missed-call");
        assertThat(notifications.get(0).get("from").asText()).isEqualTo("alice");
    }

    @Test
    void secondCallerGetsBusyAndRejectIsReported() throws Exception {
        befriend(alice, bob, "bob");
        befriend(carol, bob, "bob");
        Client a = connect(alice);
        Client b = connect(bob);
        Client c = connect(carol);

        a.send("call.invite", Map.of("to", "bob", "media", "voice"));
        String callId = a.await("call.created", d -> true).get("callId").asText();
        b.await("call.incoming", d -> true);

        c.send("call.invite", Map.of("to", "bob", "media", "voice"));
        c.await("call.busy", d -> true);

        b.send("call.reject", Map.of("callId", callId));
        a.await("call.rejected", d -> d.get("callId").asText().equals(callId));
        assertThat(getJson("/api/v1/calls", alice).get(0).get("status").asText()).isEqualTo("rejected");
    }

    @Test
    void strangersCannotCallAndRtcIsNotRelayedToOutsiders() throws Exception {
        Client a = connect(alice);
        a.send("call.invite", Map.of("to", "carol", "media", "voice"));
        a.await("call.failed", d -> d.get("reason").asText().equals("NOT_FRIENDS"));

        a.send("rtc.offer", Map.of("callId", "nope", "to", "carol", "payload", Map.of()));
        a.await("error", d -> d.get("code").asText().equals("CALL_NOT_FOUND"));
    }

    // ------------------------------------------------------------------ notifications

    @Test
    void friendRequestNotificationsArePersisted() throws Exception {
        long requestId = sendRequest(alice, "bob");
        JsonNode bobNotes = getJson("/api/v1/notifications", bob);
        assertThat(bobNotes.get(0).get("type").asText()).isEqualTo("friend-request");
        assertThat(bobNotes.get(0).get("requestId").asLong()).isEqualTo(requestId);
        assertThat(bobNotes.get(0).get("read").asBoolean()).isFalse();

        mvc.perform(post("/api/v1/friends/requests/{id}/accept", requestId).header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());
        assertThat(getJson("/api/v1/notifications", alice).get(0).get("type").asText()).isEqualTo("request-accepted");
        assertThat(getJson("/api/v1/notifications", bob).get(0).get("type").asText()).isEqualTo("request-accepted");

        mvc.perform(post("/api/v1/notifications/read-all").header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());
        assertThat(getJson("/api/v1/notifications", alice).get(0).get("read").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------------ helpers

    private long sendRequest(String fromToken, String toUsername) throws Exception {
        String body = mvc.perform(post("/api/v1/friends/requests")
                        .header("Authorization", "Bearer " + fromToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", toUsername))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asLong();
    }

    private void befriend(String fromToken, String toToken, String toUsername) throws Exception {
        long id = sendRequest(fromToken, toUsername);
        mvc.perform(post("/api/v1/friends/requests/{id}/accept", id).header("Authorization", "Bearer " + toToken))
                .andExpect(status().isOk());
    }

    private JsonNode getJson(String path, String token) throws Exception {
        String body = mvc.perform(get(path).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private Client connect(String token) {
        Client c = new Client();
        c.future = client.execute(c, "ws://localhost:{port}/ws?token={token}", port, token);
        return c;
    }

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

        void send(String type, Object data) throws Exception {
            session().sendMessage(new TextMessage(json.writeValueAsString(Map.of("type", type, "data", data))));
        }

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
    }
}
