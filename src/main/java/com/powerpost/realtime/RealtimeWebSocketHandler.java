package com.powerpost.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.powerpost.service.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The single WebSocket endpoint {@code /ws}. Frames are JSON {@code {"type": "...", "data": {...}}},
 * the format of frontend/src/services/socket.js.
 *
 * <p>Life of a connection:
 * <ol>
 *   <li>{@link JwtHandshakeInterceptor} checks the token and stores userId/username.</li>
 *   <li>{@link #afterConnectionEstablished}: wrap the session for thread-safe writes, register it, and
 *       let {@link PresenceService} announce the user (first tab only) and send a friend snapshot.</li>
 *   <li>{@link #handleTextMessage}: parse the frame and pass it to the {@link RealtimeCommandHandler}
 *       registered for its type.</li>
 *   <li>{@link #afterConnectionClosed}: always called, also when the network just drops. Unregister the
 *       tab; the user goes OFFLINE only if it was the last one. This is the {@code finally} block of
 *       {@code ClientHandler.run()} in the TCP lab.</li>
 * </ol>
 */
@Component
public class RealtimeWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(RealtimeWebSocketHandler.class);

    /** Session attribute holding the thread-safe wrapper of the session. */
    static final String OUTBOUND = "outbound";
    /** A slow client may fall this far behind before it is disconnected. */
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 512 * 1024;
    /** WebRTC SDP offers can be larger than Tomcat's 8 KB default for one incoming text frame. */
    static final int MAX_TEXT_MESSAGE_BYTES = 64 * 1024;

    private final PresenceService presenceService;
    private final RealtimeSessionRegistry sessions;
    private final ObjectMapper objectMapper;
    private final Map<String, RealtimeCommandHandler> handlersByType = new HashMap<>();
    private final List<RealtimeConnectionListener> connectionListeners;

    public RealtimeWebSocketHandler(
            PresenceService presenceService,
            RealtimeSessionRegistry sessions,
            ObjectMapper objectMapper,
            List<RealtimeCommandHandler> commandHandlers,
            List<RealtimeConnectionListener> connectionListeners
    ) {
        this.connectionListeners = connectionListeners;
        this.presenceService = presenceService;
        this.sessions = sessions;
        this.objectMapper = objectMapper;
        for (RealtimeCommandHandler handler : commandHandlers) {
            for (String type : handler.types()) {
                RealtimeCommandHandler previous = handlersByType.putIfAbsent(type, handler);
                if (previous != null) {
                    throw new IllegalStateException("WebSocket type '" + type + "' is handled by both "
                            + previous.getClass().getSimpleName() + " and " + handler.getClass().getSimpleName());
                }
            }
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(MAX_TEXT_MESSAGE_BYTES);
        // Broadcasts from other threads and replies from this thread may write at the same time;
        // the decorator queues them so frames are never interleaved on the wire.
        WebSocketSession outbound = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        session.getAttributes().put(OUTBOUND, outbound);
        boolean firstTab = presenceService.connected(userId(session), username(session), outbound);
        for (RealtimeConnectionListener listener : connectionListeners) {
            try {
                listener.connected(userId(session), outbound, firstTab);
            } catch (RuntimeException exception) {
                log.error("Connection listener {} failed", listener.getClass().getSimpleName(), exception);
            }
        }
        log.debug("WebSocket open: user {} session {}", userId(session), session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        WebSocketSession outbound = outbound(session);
        String type = null;
        try {
            JsonNode frame = objectMapper.readTree(message.getPayload());
            type = frame.path("type").asText(null);
            if (type == null || type.isBlank()) {
                sendError(outbound, null, "BAD_FRAME", "Frame must be JSON with a \"type\" field.");
                return;
            }
            RealtimeCommandHandler handler = handlersByType.get(type);
            if (handler == null) {
                sendError(outbound, type, "UNSUPPORTED_TYPE", "No handler for type " + type + ".");
                return;
            }
            JsonNode data = frame.hasNonNull("data") ? frame.get("data") : NullNode.getInstance();
            handler.handle(new RealtimeContext(userId(session), username(session), outbound), type, data);
        } catch (ApiException exception) {
            sendError(outbound, type, exception.getCode(), exception.getMessage());
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            sendError(outbound, null, "BAD_FRAME", "Frame is not valid JSON.");
        } catch (RuntimeException exception) {
            log.error("WebSocket handler failed for type {} (user {})", type, userId(session), exception);
            sendError(outbound, type, "INTERNAL_ERROR", "Something went wrong.");
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WebSocket transport error for session {}: {}", session.getId(), exception.getMessage());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        WebSocketSession outbound = (WebSocketSession) session.getAttributes().get(OUTBOUND);
        if (outbound != null) {
            boolean lastTab = presenceService.disconnected(userId(session), outbound);
            for (RealtimeConnectionListener listener : connectionListeners) {
                try {
                    listener.disconnected(userId(session), outbound, lastTab);
                } catch (RuntimeException exception) {
                    log.error("Connection listener {} failed", listener.getClass().getSimpleName(), exception);
                }
            }
        }
        log.debug("WebSocket closed: user {} session {} ({})", userId(session), session.getId(), status);
    }

    private void sendError(WebSocketSession outbound, String requestType, String code, String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.put("message", message);
        data.put("requestType", requestType);
        sessions.sendToSession(outbound, "error", data);
    }

    private static WebSocketSession outbound(WebSocketSession session) {
        return (WebSocketSession) session.getAttributes().get(OUTBOUND);
    }

    private static Long userId(WebSocketSession session) {
        return (Long) session.getAttributes().get(JwtHandshakeInterceptor.USER_ID);
    }

    private static String username(WebSocketSession session) {
        return (String) session.getAttributes().get(JwtHandshakeInterceptor.USERNAME);
    }
}
