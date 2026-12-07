package com.powerpost.realtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * userId -> every open WebSocket of that user (one per browser tab).
 *
 * <p>Same idea as {@code PresenceServer.online} in the TCP lab, with two differences: the key is the
 * user id from the JWT, and one user may have several connections at once. {@link #add} and
 * {@link #remove} run inside {@code ConcurrentHashMap.compute*}, which is atomic per key, so
 * "is this the first tab?" and "was that the last tab?" are always answered correctly even when two
 * tabs open or close at the same moment.
 *
 * <p>Sessions stored here must already be wrapped in
 * {@link org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator}: a raw
 * WebSocketSession must not be written by two threads at once.
 */
@Component
public class RealtimeSessionRegistry {

    private static final Logger log = LoggerFactory.getLogger(RealtimeSessionRegistry.class);

    private final Map<Long, Set<WebSocketSession>> sessionsByUser = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;

    public RealtimeSessionRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Adds a session; returns true if it is the user's first open session (the user just came online). */
    public boolean add(Long userId, WebSocketSession session) {
        boolean[] first = {false};
        sessionsByUser.compute(userId, (id, sessions) -> {
            if (sessions == null) {
                sessions = ConcurrentHashMap.newKeySet();
                first[0] = true;
            }
            sessions.add(session);
            return sessions;
        });
        return first[0];
    }

    /** Removes a session; returns true if it was the user's last one (the user just went offline). */
    public boolean remove(Long userId, WebSocketSession session) {
        boolean[] last = {false};
        sessionsByUser.computeIfPresent(userId, (id, sessions) -> {
            if (!sessions.remove(session)) {
                return sessions;
            }
            if (sessions.isEmpty()) {
                last[0] = true;
                return null;                 // returning null deletes the key
            }
            return sessions;
        });
        return last[0];
    }

    public boolean isOnline(Long userId) {
        return sessionsByUser.containsKey(userId);
    }

    public int sessionCount(Long userId) {
        Set<WebSocketSession> sessions = sessionsByUser.get(userId);
        return sessions == null ? 0 : sessions.size();
    }

    /** Sends {@code {"type": type, "data": data}} to every open tab of the user. Does nothing if offline. */
    public void sendToUser(Long userId, String type, Object data) {
        Set<WebSocketSession> sessions = sessionsByUser.get(userId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        TextMessage frame = frame(type, data);
        for (WebSocketSession session : sessions) {
            send(session, frame);
        }
    }

    /** Like {@link #sendToUser} but skips one tab (e.g. the tab that answered a call). */
    public void sendToUserExcept(Long userId, WebSocketSession except, String type, Object data) {
        Set<WebSocketSession> sessions = sessionsByUser.get(userId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        TextMessage frame = frame(type, data);
        for (WebSocketSession session : sessions) {
            if (session != except) {
                send(session, frame);
            }
        }
    }

    /** Sends one frame to a single session (for replies and snapshots meant for one tab only). */
    public void sendToSession(WebSocketSession session, String type, Object data) {
        send(session, frame(type, data));
    }

    private TextMessage frame(String type, Object data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", type);
        envelope.put("data", data);
        try {
            return new TextMessage(objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Cannot serialize realtime event " + type, exception);
        }
    }

    private void send(WebSocketSession session, TextMessage frame) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(frame);
        } catch (IOException | IllegalStateException exception) {
            // One broken tab must not stop delivery to the others; the close callback cleans it up.
            log.debug("Dropping frame for session {}: {}", session.getId(), exception.getMessage());
        }
    }
}
