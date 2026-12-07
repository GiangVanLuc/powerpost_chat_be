package com.powerpost.realtime;

import org.springframework.web.socket.WebSocketSession;

/**
 * Lets the chat and call modules react when a tab connects or disconnects, without editing
 * {@link RealtimeWebSocketHandler}. Presence has already been updated when these run.
 */
public interface RealtimeConnectionListener {

    /** A tab opened. {@code firstTab} is true when the user just came online. */
    default void connected(Long userId, WebSocketSession session, boolean firstTab) {
    }

    /** A tab closed (also after a network drop). {@code lastTab} is true when the user just went offline. */
    default void disconnected(Long userId, WebSocketSession session, boolean lastTab) {
    }
}
