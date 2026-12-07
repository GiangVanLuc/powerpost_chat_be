package com.powerpost.service;

import com.powerpost.dto.response.NotificationResponse;
import com.powerpost.entity.CallSession;
import com.powerpost.entity.Friendship;
import com.powerpost.entity.Notification;
import com.powerpost.entity.User;
import com.powerpost.enums.FriendshipStatus;
import com.powerpost.enums.NotificationType;
import com.powerpost.mapper.UserMapper;
import com.powerpost.repository.FriendshipRepository;
import com.powerpost.repository.NotificationRepository;
import com.powerpost.repository.UserRepository;
import com.powerpost.service.event.FriendEvents;
import com.powerpost.util.TimeUtils;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Stored notifications (friend requests, accepted requests, missed calls), so the bell still shows
 * them after a reload. The live toast/badge for the same events comes from the WebSocket frames.
 *
 * <p>Friend events are handled with a plain {@code @EventListener}, i.e. inside FriendService's
 * transaction: the notification is saved together with the friendship change, or not at all.
 */
@Service
public class NotificationService {

    private static final int LIMIT = 50;

    private final NotificationRepository notifications;
    private final UserRepository users;
    private final FriendshipRepository friendships;
    private final UserMapper userMapper;

    public NotificationService(
            NotificationRepository notifications,
            UserRepository users,
            FriendshipRepository friendships,
            UserMapper userMapper
    ) {
        this.notifications = notifications;
        this.users = users;
        this.friendships = friendships;
        this.userMapper = userMapper;
    }

    @EventListener
    public void onRequestSent(FriendEvents.RequestSent event) {
        Friendship friendship = friendships.getReferenceById(event.requestId());
        // A request sent again after a rejection replaces the old notification.
        notifications.deleteAll(notifications.findForFriendship(event.targetId(), NotificationType.FRIEND_REQUEST, event.requestId()));
        notifications.save(new Notification(
                users.getReferenceById(event.targetId()),
                users.getReferenceById(event.requester().id()),
                NotificationType.FRIEND_REQUEST,
                "sent you a friend request"
        ).withFriendship(friendship));
    }

    @EventListener
    public void onRequestAccepted(FriendEvents.RequestAccepted event) {
        Long accepterId = event.accepter().id();
        Friendship friendship = friendships.findBetween(accepterId, event.requesterId()).orElse(null);
        if (friendship != null) {
            notifications.findForFriendship(accepterId, NotificationType.FRIEND_REQUEST, friendship.getId())
                    .forEach(Notification::becomeFriendAdded);
        }
        notifications.save(new Notification(
                users.getReferenceById(event.requesterId()),
                users.getReferenceById(accepterId),
                NotificationType.REQUEST_ACCEPTED,
                "accepted your friend request"
        ).withFriendship(friendship));
    }

    /** Called by the call module inside its transaction. */
    public void missedCall(User recipient, User caller, CallSession call) {
        String media = call.getCallType().json();
        notifications.save(new Notification(recipient, caller, NotificationType.MISSED_CALL, "missed " + media + " call")
                .withCallSession(call));
    }

    @Transactional(readOnly = true)
    public List<NotificationResponse> list(Long meId) {
        Set<Long> friendIds = new HashSet<>(friendships.findFriendIds(meId));
        return notifications.findRecent(meId, PageRequest.of(0, LIMIT)).stream()
                .filter(n -> !isStaleRequest(n))
                .map(n -> {
                    User actor = n.getActor();
                    return new NotificationResponse(
                            n.getId(),
                            n.getType(),
                            actor == null ? null : actor.getUsername(),
                            n.getFriendship() == null ? null : n.getFriendship().getId(),
                            n.getText(),
                            TimeUtils.toInstant(n.getCreatedAt()),
                            n.getReadAt() != null,
                            actor == null ? null : userMapper.toPublic(actor, friendIds.contains(actor.getId()))
                    );
                })
                .toList();
    }

    @Transactional
    public void markAllRead(Long meId) {
        notifications.markAllRead(meId, LocalDateTime.now(ZoneOffset.UTC));
    }

    @Transactional
    public void markRead(Long meId, Long notificationId) {
        notifications.findOwned(notificationId, meId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND", "Notification was not found."))
                .markRead();
    }

    /** A friend request that was rejected or withdrawn must not keep showing Accept / Reject buttons. */
    private static boolean isStaleRequest(Notification n) {
        if (n.getType() != NotificationType.FRIEND_REQUEST) {
            return false;
        }
        Friendship f = n.getFriendship();
        return f == null
                || f.getStatus() != FriendshipStatus.PENDING
                || n.getActor() == null
                || !Objects.equals(f.getRequester().getId(), n.getActor().getId());
    }
}
