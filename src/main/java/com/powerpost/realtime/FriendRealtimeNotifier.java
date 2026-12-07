package com.powerpost.realtime;

import com.powerpost.service.event.FriendEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pushes friend changes to the other person's open tabs. Runs AFTER_COMMIT: if the database change
 * fails, nothing is sent. Event names and data match the handlers in frontend/src/store/AppStore.jsx.
 */
@Component
public class FriendRealtimeNotifier {

    private final RealtimeSessionRegistry sessions;
    private final PresenceService presenceService;

    public FriendRealtimeNotifier(RealtimeSessionRegistry sessions, PresenceService presenceService) {
        this.sessions = sessions;
        this.presenceService = presenceService;
    }

    /** {@code friend.request {id, username, user}} to the receiver. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRequestSent(FriendEvents.RequestSent event) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", event.requestId());
        data.put("username", event.requester().username());
        data.put("user", event.requester());
        sessions.sendToUser(event.targetId(), "friend.request", data);
    }

    /** {@code friend.accepted {username, user}} to the requester, then both see each other's presence. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRequestAccepted(FriendEvents.RequestAccepted event) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("username", event.accepter().username());
        data.put("user", event.accepter());
        sessions.sendToUser(event.requesterId(), "friend.accepted", data);
        presenceService.friendshipCreated(
                event.accepter().id(), event.accepter().username(),
                event.requesterId(), event.requesterUsername()
        );
    }

    /** {@code friend.removed {username}} to the other person; both now see each other as offline. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onFriendRemoved(FriendEvents.FriendRemoved event) {
        sessions.sendToUser(event.otherId(), "friend.removed", Map.of("username", event.removerUsername()));
        presenceService.friendshipRemoved(event.removerId(), event.removerUsername(), event.otherId(), event.otherUsername());
    }
}
