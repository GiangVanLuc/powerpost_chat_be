package com.powerpost.call;

import com.fasterxml.jackson.databind.JsonNode;
import com.powerpost.realtime.RealtimeCommandHandler;
import com.powerpost.realtime.RealtimeConnectionListener;
import com.powerpost.realtime.RealtimeContext;
import com.powerpost.realtime.RealtimeSessionRegistry;
import com.powerpost.service.ApiException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Routes {@code call.*} and {@code rtc.*} frames to {@link CallService}. */
@Component
public class CallCommandHandler implements RealtimeCommandHandler, RealtimeConnectionListener {

    private final CallService callService;
    private final RealtimeSessionRegistry sessions;

    public CallCommandHandler(CallService callService, RealtimeSessionRegistry sessions) {
        this.callService = callService;
        this.sessions = sessions;
    }

    @Override
    public Set<String> types() {
        return Set.of("call.invite", "call.accept", "call.reject", "call.end", "call.connected",
                "rtc.offer", "rtc.answer", "rtc.ice");
    }

    @Override
    public void handle(RealtimeContext ctx, String type, JsonNode data) {
        String callId = data.path("callId").asText(null);
        switch (type) {
            case "call.invite" -> {
                try {
                    callService.invite(ctx, data.path("to").asText(null), data.path("media").asText(null));
                } catch (ApiException exception) {
                    // Let the caller's screen leave the "Calling…" state with a reason.
                    Map<String, Object> failed = new LinkedHashMap<>();
                    failed.put("callId", null);
                    failed.put("reason", exception.getCode());
                    failed.put("message", exception.getMessage());
                    sessions.sendToSession(ctx.session(), "call.failed", failed);
                    throw exception;
                }
            }
            case "call.accept" -> callService.accept(ctx, callId);
            case "call.reject" -> callService.reject(ctx, callId);
            case "call.end" -> callService.end(ctx, callId);
            case "call.connected" -> callService.connected(ctx, callId);
            default -> callService.relay(ctx, type, data);
        }
    }

    @Override
    public void disconnected(Long userId, WebSocketSession session, boolean lastTab) {
        callService.onDisconnected(userId, session, lastTab);
    }
}
