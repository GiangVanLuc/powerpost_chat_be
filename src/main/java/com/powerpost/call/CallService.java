package com.powerpost.call;

import com.fasterxml.jackson.databind.JsonNode;
import com.powerpost.entity.User;
import com.powerpost.enums.CallMedia;
import com.powerpost.enums.CallStatus;
import com.powerpost.mapper.UserMapper;
import com.powerpost.realtime.PresenceService;
import com.powerpost.realtime.RealtimeContext;
import com.powerpost.realtime.RealtimeSessionRegistry;
import com.powerpost.service.ApiException;
import com.powerpost.service.FriendService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Call state machine and WebRTC signaling relay (DEV-3).
 *
 * <pre>
 *   invite ──▶ RINGING ──accept──▶ CONNECTING ──media up──▶ CONNECTED ──end──▶ ENDED
 *                 │ reject ─▶ REJECTED     │ 20 s ─▶ FAILED
 *                 │ 30 s / cancel ─▶ MISSED
 * </pre>
 *
 * <p>Rules: a user is in at most one active call ({@link ActiveCallRegistry}); only friends may call
 * each other; every transition happens under {@code synchronized (call)} and first re-checks the
 * state, so e.g. an accept that races the 30 s timer is either accepted or missed, never both.
 * The server never touches media: it only forwards {@code rtc.offer/answer/ice} between the two
 * tabs taking part in the call.
 */
@Service
public class CallService {

    private static final Logger log = LoggerFactory.getLogger(CallService.class);

    private final ActiveCallRegistry registry;
    private final CallStore store;
    private final RealtimeSessionRegistry sessions;
    private final PresenceService presence;
    private final FriendService friendService;
    private final UserMapper userMapper;
    private final ScheduledExecutorService timers = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "call-timer");
        t.setDaemon(true);
        return t;
    });
    private final long ringTimeoutMs;
    private final long connectTimeoutMs;

    public CallService(
            ActiveCallRegistry registry,
            CallStore store,
            RealtimeSessionRegistry sessions,
            PresenceService presence,
            FriendService friendService,
            UserMapper userMapper,
            @Value("${app.call.ring-timeout-ms:30000}") long ringTimeoutMs,
            @Value("${app.call.connect-timeout-ms:20000}") long connectTimeoutMs
    ) {
        this.registry = registry;
        this.store = store;
        this.sessions = sessions;
        this.presence = presence;
        this.friendService = friendService;
        this.userMapper = userMapper;
        this.ringTimeoutMs = ringTimeoutMs;
        this.connectTimeoutMs = connectTimeoutMs;
    }

    @PreDestroy
    void shutdown() {
        timers.shutdownNow();
    }

    // ------------------------------------------------------------------ client commands

    /** {@code call.invite {to, media}} */
    public void invite(RealtimeContext ctx, String toUsername, String mediaValue) {
        CallMedia media = CallMedia.parse(mediaValue);
        if (media == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "media must be voice or video.");
        }
        User callee = store.findActiveUser(toUsername);
        if (callee.getId().equals(ctx.userId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_CALL", "You cannot call yourself.");
        }
        if (!friendService.areFriends(ctx.userId(), callee.getId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_FRIENDS", "You can only call your friends.");
        }

        ActiveCall call = new ActiveCall(UUID.randomUUID().toString(), ctx.userId(), ctx.username(),
                callee.getId(), callee.getUsername(), media, ctx.session());
        sessions.sendToSession(ctx.session(), "call.created", Map.of("callId", call.id, "peer", call.calleeUsername, "media", media));

        if (!presence.isOnline(callee.getId())) {
            store.createFinished(call, CallStatus.MISSED, "OFFLINE");
            sessions.sendToSession(ctx.session(), "call.missed", Map.of("callId", call.id));
            return;
        }
        if (!registry.reserve(call)) {
            store.createFinished(call, CallStatus.MISSED, "BUSY");
            sessions.sendToSession(ctx.session(), "call.busy", Map.of("callId", call.id));
            return;
        }
        try {
            store.create(call);
        } catch (RuntimeException exception) {
            registry.release(call);
            throw exception;
        }

        synchronized (call) {
            Map<String, Object> incoming = new LinkedHashMap<>();
            incoming.put("callId", call.id);
            incoming.put("from", call.callerUsername);
            incoming.put("media", media);
            incoming.put("user", userMapper.toFriendView(store.findActiveUser(call.callerUsername)));
            sessions.sendToUser(call.calleeId, "call.incoming", incoming);
            sessions.sendToSession(call.callerSession, "call.ringing", Map.of("callId", call.id));
            call.timer = timers.schedule(() -> onRingTimeout(call), ringTimeoutMs, TimeUnit.MILLISECONDS);
        }
    }

    /** {@code call.accept {callId}} from one of the callee's tabs. */
    public void accept(RealtimeContext ctx, String callId) {
        ActiveCall call = findOwnCall(ctx, callId);
        synchronized (call) {
            if (call.state != CallStatus.RINGING || !call.calleeId.equals(ctx.userId())) {
                throw new ApiException(HttpStatus.CONFLICT, "CALL_NOT_RINGING", "This call can no longer be answered.");
            }
            call.cancelTimer();
            call.state = CallStatus.CONNECTING;
            call.calleeSession = ctx.session();
            store.answered(call.id);
            presence.setInCall(call.callerId, true);
            presence.setInCall(call.calleeId, true);
            sessions.sendToSession(call.callerSession, "call.accepted", Map.of("callId", call.id));
            // Other tabs of the callee stop ringing.
            sessions.sendToUserExcept(call.calleeId, ctx.session(), "call.dismissed", Map.of("callId", call.id));
            call.timer = timers.schedule(() -> onConnectTimeout(call), connectTimeoutMs, TimeUnit.MILLISECONDS);
        }
    }

    /** {@code call.connected {callId}}: a browser reports that media is flowing. */
    public void connected(RealtimeContext ctx, String callId) {
        ActiveCall call = findOwnCall(ctx, callId);
        synchronized (call) {
            if (call.state != CallStatus.CONNECTING) {
                return;
            }
            call.cancelTimer();
            call.state = CallStatus.CONNECTED;
            store.connected(call.id);
        }
    }

    /** {@code call.reject {callId, reason?}} */
    public void reject(RealtimeContext ctx, String callId) {
        ActiveCall call = registry.get(callId);
        if (call == null || !call.involves(ctx.userId())) {
            return;                                  // already over: nothing to do
        }
        synchronized (call) {
            if (call.state != CallStatus.RINGING) {
                return;
            }
            if (ctx.userId().equals(call.callerId)) {
                cancelByCaller(call);
                return;
            }
            finish(call, CallStatus.REJECTED, "REJECTED");
            sessions.sendToSession(call.callerSession, "call.rejected", Map.of("callId", call.id));
            sessions.sendToUserExcept(call.calleeId, ctx.session(), "call.dismissed", Map.of("callId", call.id));
        }
    }

    /** {@code call.end {callId}}: hang up, or cancel while it is still ringing. */
    public void end(RealtimeContext ctx, String callId) {
        ActiveCall call = registry.get(callId);
        if (call == null || !call.involves(ctx.userId())) {
            return;
        }
        synchronized (call) {
            if (call.state.isFinal()) {
                return;
            }
            boolean byCaller = ctx.userId().equals(call.callerId);
            if (call.state == CallStatus.RINGING) {
                if (byCaller) {
                    cancelByCaller(call);
                } else {
                    finish(call, CallStatus.REJECTED, "REJECTED");
                    sessions.sendToSession(call.callerSession, "call.rejected", Map.of("callId", call.id));
                }
                return;
            }
            boolean wasConnected = call.state == CallStatus.CONNECTED;
            finish(call, CallStatus.ENDED, wasConnected ? "HANGUP" : "CANCELLED");
            sendToOther(call, ctx.userId(), "call.ended", Map.of("callId", call.id));
        }
    }

    /** {@code rtc.offer / rtc.answer / rtc.ice {callId, to, payload}}: forwarded only between the two call tabs. */
    public void relay(RealtimeContext ctx, String type, JsonNode data) {
        ActiveCall call = findOwnCall(ctx, data.path("callId").asText(null));
        WebSocketSession target;
        synchronized (call) {
            if (call.state.isFinal() || call.calleeSession == null) {
                throw new ApiException(HttpStatus.CONFLICT, "CALL_NOT_ACTIVE", "This call is not connected.");
            }
            boolean fromCaller = ctx.userId().equals(call.callerId);
            WebSocketSession own = fromCaller ? call.callerSession : call.calleeSession;
            if (own != ctx.session()) {
                throw new ApiException(HttpStatus.FORBIDDEN, "WRONG_TAB", "This call is running in another tab.");
            }
            String expectedPeer = fromCaller ? call.calleeUsername : call.callerUsername;
            String to = data.path("to").asText(null);
            if (to != null && !to.equalsIgnoreCase(expectedPeer)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "WRONG_PEER", "Signaling can only go to the other side of the call.");
            }
            target = fromCaller ? call.calleeSession : call.callerSession;
        }
        Map<String, Object> forwarded = new LinkedHashMap<>();
        forwarded.put("callId", call.id);
        forwarded.put("from", ctx.username());
        forwarded.put("payload", data.get("payload"));
        sessions.sendToSession(target, type, forwarded);
    }

    // ------------------------------------------------------------------ connection loss & timers

    /** A tab closed: a call that depends on it cannot continue. */
    public void onDisconnected(Long userId, WebSocketSession session, boolean lastTab) {
        ActiveCall call = registry.ofUser(userId);
        if (call == null) {
            return;
        }
        synchronized (call) {
            if (call.state.isFinal()) {
                return;
            }
            boolean isCaller = userId.equals(call.callerId);
            if (call.state == CallStatus.RINGING) {
                if (isCaller && session == call.callerSession) {
                    cancelByCaller(call);
                } else if (!isCaller && lastTab) {
                    finish(call, CallStatus.MISSED, "NO_ANSWER");
                    sessions.sendToSession(call.callerSession, "call.missed", Map.of("callId", call.id));
                }
                return;
            }
            WebSocketSession own = isCaller ? call.callerSession : call.calleeSession;
            if (session != own) {
                return;
            }
            if (call.state == CallStatus.CONNECTED) {
                finish(call, CallStatus.ENDED, "DISCONNECTED");
                sendToOther(call, userId, "call.ended", Map.of("callId", call.id));
            } else {
                finish(call, CallStatus.FAILED, "DISCONNECTED");
                sendToOther(call, userId, "call.failed", Map.of("callId", call.id, "reason", "DISCONNECTED"));
            }
        }
    }

    private void onRingTimeout(ActiveCall call) {
        try {
            synchronized (call) {
                if (call.state != CallStatus.RINGING) {
                    return;                          // answered/rejected just before the timer fired
                }
                finish(call, CallStatus.MISSED, "NO_ANSWER");
                sessions.sendToSession(call.callerSession, "call.missed", Map.of("callId", call.id));
                sessions.sendToUser(call.calleeId, "call.missed", missedForCallee(call));
            }
        } catch (RuntimeException exception) {
            log.error("Ring timeout failed for call {}", call.id, exception);
        }
    }

    private void onConnectTimeout(ActiveCall call) {
        try {
            synchronized (call) {
                if (call.state != CallStatus.CONNECTING) {
                    return;
                }
                finish(call, CallStatus.FAILED, "MEDIA_TIMEOUT");
                Map<String, Object> data = Map.of("callId", call.id, "reason", "MEDIA_TIMEOUT");
                sessions.sendToSession(call.callerSession, "call.failed", data);
                if (call.calleeSession != null) {
                    sessions.sendToSession(call.calleeSession, "call.failed", data);
                }
            }
        } catch (RuntimeException exception) {
            log.error("Connect timeout failed for call {}", call.id, exception);
        }
    }

    // ------------------------------------------------------------------ helpers (caller holds the call lock)

    private void cancelByCaller(ActiveCall call) {
        finish(call, CallStatus.MISSED, "CANCELLED");
        sessions.sendToUser(call.calleeId, "call.missed", missedForCallee(call));
    }

    private void finish(ActiveCall call, CallStatus status, String reason) {
        boolean wasActive = call.state == CallStatus.CONNECTING || call.state == CallStatus.CONNECTED;
        call.cancelTimer();
        call.state = status;
        registry.release(call);
        if (wasActive) {
            presence.setInCall(call.callerId, false);
            presence.setInCall(call.calleeId, false);
        }
        store.finish(call.id, status, reason);
    }

    private void sendToOther(ActiveCall call, Long fromUserId, String type, Object data) {
        if (fromUserId.equals(call.callerId)) {
            if (call.calleeSession != null) {
                sessions.sendToSession(call.calleeSession, type, data);
            } else {
                sessions.sendToUser(call.calleeId, type, data);
            }
        } else {
            sessions.sendToSession(call.callerSession, type, data);
        }
    }

    private static Map<String, Object> missedForCallee(ActiveCall call) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("callId", call.id);
        data.put("from", call.callerUsername);
        data.put("media", call.media);
        return data;
    }

    private ActiveCall findOwnCall(RealtimeContext ctx, String callId) {
        ActiveCall call = registry.get(callId);
        if (call == null || !call.involves(ctx.userId())) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CALL_NOT_FOUND", "Call was not found or is already over.");
        }
        return call;
    }
}
