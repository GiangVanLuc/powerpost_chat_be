package com.powerpost.call;

import com.powerpost.dto.response.CallHistoryResponse;
import com.powerpost.entity.CallSession;
import com.powerpost.entity.User;
import com.powerpost.enums.AccountStatus;
import com.powerpost.enums.CallStatus;
import com.powerpost.mapper.UserMapper;
import com.powerpost.repository.CallSessionRepository;
import com.powerpost.repository.FriendshipRepository;
import com.powerpost.repository.UserRepository;
import com.powerpost.service.ApiException;
import com.powerpost.service.NotificationService;
import com.powerpost.util.TimeUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Database side of calls: the call_sessions history and missed-call notifications. */
@Service
public class CallStore {

    private static final int HISTORY_LIMIT = 100;

    private final CallSessionRepository callSessions;
    private final UserRepository users;
    private final FriendshipRepository friendships;
    private final NotificationService notificationService;
    private final UserMapper userMapper;

    public CallStore(
            CallSessionRepository callSessions,
            UserRepository users,
            FriendshipRepository friendships,
            NotificationService notificationService,
            UserMapper userMapper
    ) {
        this.callSessions = callSessions;
        this.users = users;
        this.friendships = friendships;
        this.notificationService = notificationService;
        this.userMapper = userMapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void closeAbandonedCalls() {
        callSessions.closeAbandoned(LocalDateTime.now(ZoneOffset.UTC));
    }

    @Transactional(readOnly = true)
    public User findActiveUser(String username) {
        String value = username == null ? "" : username.trim();
        if (value.startsWith("@")) {
            value = value.substring(1);
        }
        return users.findByUsernameIgnoreCase(value.toLowerCase(Locale.ROOT))
                .filter(u -> u.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found."));
    }

    @Transactional
    public void create(ActiveCall call) {
        callSessions.save(new CallSession(call.id, users.getReferenceById(call.callerId),
                users.getReferenceById(call.calleeId), call.media));
    }

    /** A call that ended before it could ring (callee offline or busy). */
    @Transactional
    public void createFinished(ActiveCall call, CallStatus status, String reason) {
        CallSession session = callSessions.save(new CallSession(call.id, users.getReferenceById(call.callerId),
                users.getReferenceById(call.calleeId), call.media));
        session.finish(status, reason);
        if (status == CallStatus.MISSED) {
            notificationService.missedCall(session.getReceiver(), session.getCaller(), session);
        }
    }

    @Transactional
    public void answered(String callId) {
        callSessions.findByCallUuid(callId).ifPresent(CallSession::answered);
    }

    @Transactional
    public void connected(String callId) {
        callSessions.findByCallUuid(callId).ifPresent(CallSession::connected);
    }

    @Transactional
    public void finish(String callId, CallStatus status, String reason) {
        callSessions.findByCallUuid(callId).ifPresent(session -> {
            session.finish(status, reason);
            if (status == CallStatus.MISSED) {
                notificationService.missedCall(session.getReceiver(), session.getCaller(), session);
            }
        });
    }

    @Transactional(readOnly = true)
    public List<CallHistoryResponse> history(Long meId) {
        Set<Long> friendIds = new HashSet<>(friendships.findFriendIds(meId));
        return callSessions.findHistory(meId, PageRequest.of(0, HISTORY_LIMIT)).stream()
                .filter(c -> c.getStatus().isFinal())
                .map(c -> {
                    boolean outgoing = c.getCaller().getId().equals(meId);
                    User peer = outgoing ? c.getReceiver() : c.getCaller();
                    String status = viewStatus(c, outgoing);
                    return new CallHistoryResponse(
                            c.getCallUuid(),
                            peer.getUsername(),
                            outgoing ? "outgoing" : "incoming",
                            c.getCallType(),
                            status,
                            TimeUtils.toInstant(c.getStartedAt()),
                            "completed".equals(status) ? c.getDurationSeconds() : null,
                            userMapper.toPublic(peer, friendIds.contains(peer.getId()))
                    );
                })
                .toList();
    }

    private static String viewStatus(CallSession c, boolean outgoing) {
        return switch (c.getStatus()) {
            case ENDED -> c.getConnectedAt() != null ? "completed" : "cancelled";
            case MISSED -> outgoing && "CANCELLED".equals(c.getEndReason()) ? "cancelled" : "missed";
            case REJECTED -> "rejected";
            default -> "failed";
        };
    }
}
