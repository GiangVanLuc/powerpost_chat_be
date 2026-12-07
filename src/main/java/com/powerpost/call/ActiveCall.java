package com.powerpost.call;

import com.powerpost.enums.CallMedia;
import com.powerpost.enums.CallStatus;
import org.springframework.web.socket.WebSocketSession;

import java.util.concurrent.ScheduledFuture;

/**
 * Live state of one call, kept in memory while it is active. Every state change happens inside
 * {@code synchronized (call)}, so a timeout and a user action can never both win.
 */
public final class ActiveCall {

    final String id;
    final Long callerId;
    final String callerUsername;
    final Long calleeId;
    final String calleeUsername;
    final CallMedia media;
    /** The tab that placed the call; signaling for the caller goes only there. */
    final WebSocketSession callerSession;
    /** The tab that answered; null while ringing (every tab of the callee rings). */
    WebSocketSession calleeSession;
    CallStatus state = CallStatus.RINGING;
    ScheduledFuture<?> timer;

    ActiveCall(String id, Long callerId, String callerUsername, Long calleeId, String calleeUsername,
               CallMedia media, WebSocketSession callerSession) {
        this.id = id;
        this.callerId = callerId;
        this.callerUsername = callerUsername;
        this.calleeId = calleeId;
        this.calleeUsername = calleeUsername;
        this.media = media;
        this.callerSession = callerSession;
    }

    boolean involves(Long userId) {
        return callerId.equals(userId) || calleeId.equals(userId);
    }

    void cancelTimer() {
        if (timer != null) {
            timer.cancel(false);
            timer = null;
        }
    }

    public String id() {
        return id;
    }

    public CallStatus state() {
        return state;
    }
}
