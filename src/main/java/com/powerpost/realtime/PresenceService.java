package com.powerpost.realtime;

import com.powerpost.entity.Friendship;
import com.powerpost.entity.User;
import com.powerpost.enums.FriendshipStatus;
import com.powerpost.enums.PresenceStatus;
import com.powerpost.repository.FriendshipRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.WebSocketSession;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is ONLINE / OFFLINE / IN_CALL, and telling friends when that changes.
 *
 * <p>Rules (doc 09, "Presence multi-tab"):
 * <ul>
 *   <li>A user is ONLINE while at least one tab is connected, OFFLINE only after the last tab closes.</li>
 *   <li>Presence is only sent to accepted friends, never to strangers.</li>
 *   <li>Each user has its own lock, so the "online" and "offline" broadcasts of one user always leave in
 *       the order the changes happened, while different users never wait for each other.</li>
 * </ul>
 * State lives in memory: after a restart every user is OFFLINE until their browser reconnects, and
 * {@code lastSeen} is only known for users who disconnected since the server started.
 */
@Service
public class PresenceService {

    public static final String EVENT_TYPE = "presence";

    private final RealtimeSessionRegistry sessions;
    private final FriendshipRepository friendships;

    private final Set<Long> inCall = ConcurrentHashMap.newKeySet();
    private final Map<Long, Instant> lastSeen = new ConcurrentHashMap<>();
    private final Map<Long, String> usernames = new ConcurrentHashMap<>();
    private final Map<Long, Object> locks = new ConcurrentHashMap<>();

    public PresenceService(RealtimeSessionRegistry sessions, FriendshipRepository friendships) {
        this.sessions = sessions;
        this.friendships = friendships;
    }

    /**
     * Called when a tab connects. Tells friends if this is the first tab, then sends this tab a snapshot.
     * Returns true if this was the user's first open tab.
     */
    public boolean connected(Long userId, String username, WebSocketSession session) {
        usernames.put(userId, username);
        boolean first;
        synchronized (lockFor(userId)) {
            first = sessions.add(userId, session);
            if (first) {
                lastSeen.remove(userId);
                broadcastToFriends(userId);
            }
        }
        sendFriendSnapshot(userId, session);
        return first;
    }

    /** Called when a tab closes. Tells friends only if it was the last tab; returns true in that case. */
    public boolean disconnected(Long userId, WebSocketSession session) {
        synchronized (lockFor(userId)) {
            if (sessions.remove(userId, session)) {
                lastSeen.put(userId, Instant.now());
                inCall.remove(userId);
                broadcastToFriends(userId);
                return true;
            }
            return false;
        }
    }

    /**
     * For the call module (DEV-3): mark a user as in a call or back to online.
     * Does nothing for a user who is not connected.
     */
    public void setInCall(Long userId, boolean value) {
        synchronized (lockFor(userId)) {
            if (!sessions.isOnline(userId)) {
                return;
            }
            boolean changed = value ? inCall.add(userId) : inCall.remove(userId);
            if (changed) {
                broadcastToFriends(userId);
            }
        }
    }

    public PresenceStatus statusOf(Long userId) {
        if (!sessions.isOnline(userId)) {
            return PresenceStatus.OFFLINE;
        }
        return inCall.contains(userId) ? PresenceStatus.IN_CALL : PresenceStatus.ONLINE;
    }

    /** When the user was last connected; null while they are online or if unknown. */
    public Instant lastSeenOf(Long userId) {
        return sessions.isOnline(userId) ? null : lastSeen.get(userId);
    }

    public boolean isOnline(Long userId) {
        return sessions.isOnline(userId);
    }

    /** Two users just became friends: show each one the other's current status right away. */
    public void friendshipCreated(Long userA, String usernameA, Long userB, String usernameB) {
        sessions.sendToUser(userA, EVENT_TYPE, eventFor(userB, usernameB));
        sessions.sendToUser(userB, EVENT_TYPE, eventFor(userA, usernameA));
    }

    /** They are no longer friends: each side now sees the other as offline. */
    public void friendshipRemoved(Long userA, String usernameA, Long userB, String usernameB) {
        sessions.sendToUser(userA, EVENT_TYPE, new PresenceEvent(userB, usernameB, PresenceStatus.OFFLINE, null));
        sessions.sendToUser(userB, EVENT_TYPE, new PresenceEvent(userA, usernameA, PresenceStatus.OFFLINE, null));
    }

    private void broadcastToFriends(Long userId) {
        PresenceEvent event = eventFor(userId, usernames.get(userId));
        for (Long friendId : friendships.findFriendIds(userId)) {
            sessions.sendToUser(friendId, EVENT_TYPE, event);
        }
    }

    /**
     * A tab that just (re)connected may have missed changes while it was away, so it gets the current
     * status of every friend (doc 05, "Reconnect": presence is resynced by the server).
     */
    private void sendFriendSnapshot(Long userId, WebSocketSession session) {
        List<Friendship> accepted = friendships.findAllOfUser(userId, FriendshipStatus.ACCEPTED);
        for (Friendship friendship : accepted) {
            User friend = friendship.otherUser(userId);
            sessions.sendToSession(session, EVENT_TYPE, eventFor(friend.getId(), friend.getUsername()));
        }
    }

    private PresenceEvent eventFor(Long userId, String username) {
        return new PresenceEvent(userId, username, statusOf(userId), lastSeenOf(userId));
    }

    private Object lockFor(Long userId) {
        return locks.computeIfAbsent(userId, id -> new Object());
    }
}
