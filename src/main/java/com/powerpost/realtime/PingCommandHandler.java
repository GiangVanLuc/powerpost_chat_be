package com.powerpost.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * {@code {"type":"ping"}} -> {@code {"type":"pong","data":{"at":"..."}}}.
 * Handy to check a connection by hand, and the smallest example of a {@link RealtimeCommandHandler}.
 */
@Component
public class PingCommandHandler implements RealtimeCommandHandler {

    private final RealtimeSessionRegistry sessions;

    public PingCommandHandler(RealtimeSessionRegistry sessions) {
        this.sessions = sessions;
    }

    @Override
    public Set<String> types() {
        return Set.of("ping");
    }

    @Override
    public void handle(RealtimeContext context, String type, JsonNode data) {
        sessions.sendToSession(context.session(), "pong", Map.of("at", Instant.now()));
    }
}
