package com.powerpost.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.powerpost.service.ApiException;
import com.powerpost.service.ChatService;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Chat frames (DEV-2):
 * <ul>
 *   <li>{@code message.send {to, text, clientId}} -> {@code message.status} to the sender,
 *       {@code message.new} to the recipient.</li>
 *   <li>{@code message.read {peer}} -> {@code message.status read} to the peer.</li>
 * </ul>
 * When a user's first tab connects, messages sent to them while offline become "delivered".
 */
@Component
public class ChatCommandHandler implements RealtimeCommandHandler, RealtimeConnectionListener {

    private final ChatService chatService;
    private final RealtimeSessionRegistry sessions;

    public ChatCommandHandler(ChatService chatService, RealtimeSessionRegistry sessions) {
        this.chatService = chatService;
        this.sessions = sessions;
    }

    @Override
    public Set<String> types() {
        return Set.of("message.send", "message.read");
    }

    @Override
    public void handle(RealtimeContext context, String type, JsonNode data) {
        if ("message.read".equals(type)) {
            chatService.markRead(context.userId(), context.username(), data.path("peer").asText(null));
            return;
        }
        String to = data.path("to").asText(null);
        String clientId = data.path("clientId").asText(null);
        try {
            chatService.send(context.userId(), context.username(), to, data.path("text").asText(null), clientId);
        } catch (ApiException exception) {
            // The bubble would otherwise spin forever: mark it failed so the user can retry.
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("clientId", clientId);
            failed.put("peer", to);
            failed.put("status", "failed");
            failed.put("code", exception.getCode());
            sessions.sendToSession(context.session(), "message.status", failed);
            throw exception;
        }
    }

    @Override
    public void connected(Long userId, WebSocketSession session, boolean firstTab) {
        if (firstTab) {
            chatService.deliverPending(userId);
        }
    }
}
