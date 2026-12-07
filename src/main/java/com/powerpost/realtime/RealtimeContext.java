package com.powerpost.realtime;

import org.springframework.web.socket.WebSocketSession;

/**
 * Who sent a WebSocket frame. {@code userId} comes from the JWT checked at handshake time, never from
 * the frame itself (doc 09: "Không lấy senderId/callerId từ client làm nguồn tin cậy").
 *
 * @param session the sender's tab, already safe for concurrent writes
 */
public record RealtimeContext(Long userId, String username, WebSocketSession session) {
}
