package com.powerpost.service;

import com.powerpost.dto.request.SendFriendRequestRequest;
import com.powerpost.dto.response.FriendRequestResponse;
import com.powerpost.dto.response.FriendRequestsResponse;
import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.entity.Friendship;
import com.powerpost.entity.User;
import com.powerpost.enums.AccountStatus;
import com.powerpost.enums.FriendshipStatus;
import com.powerpost.mapper.UserMapper;
import com.powerpost.repository.FriendshipRepository;
import com.powerpost.repository.UserRepository;
import com.powerpost.service.event.FriendEvents;
import com.powerpost.util.TimeUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Friend requests and the friend list.
 *
 * <p>Every rule here is checked against the user id taken from the JWT ({@code meId}); the client never
 * says who it is. A request id that does not belong to the caller answers 404, not 403, so nobody can
 * probe which request ids exist.
 */
@Service
public class FriendService {

    private final FriendshipRepository friendshipRepository;
    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final ApplicationEventPublisher events;

    public FriendService(
            FriendshipRepository friendshipRepository,
            UserRepository userRepository,
            UserMapper userMapper,
            ApplicationEventPublisher events
    ) {
        this.friendshipRepository = friendshipRepository;
        this.userRepository = userRepository;
        this.userMapper = userMapper;
        this.events = events;
    }

    @Transactional
    public FriendRequestResponse sendRequest(Long meId, SendFriendRequestRequest request) {
        User me = findActiveUser(meId);
        User target = resolveTarget(request);
        if (target.getId().equals(meId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_REQUEST", "You cannot send a friend request to yourself.");
        }

        // Lock the pair's row (if any) so a concurrent accept/reject cannot change it under us.
        Friendship friendship = friendshipRepository.findBetweenForUpdate(meId, target.getId()).orElse(null);
        if (friendship == null) {
            friendship = Friendship.request(me, target);
            try {
                friendshipRepository.saveAndFlush(friendship);
            } catch (DataIntegrityViolationException | PessimisticLockingFailureException exception) {
                // The other user sent a request to us at the same instant. Either the UNIQUE pair
                // constraint rejected our row, or MySQL picked us as the loser of the deadlock between
                // the two gap locks taken by "SELECT ... FOR UPDATE" on a row that did not exist yet.
                throw requestExists();
            }
        } else {
            switch (friendship.getStatus()) {
                case ACCEPTED -> throw new ApiException(HttpStatus.CONFLICT, "ALREADY_FRIENDS", "You are already friends.");
                case PENDING -> throw friendship.isRequestedBy(meId)
                        ? requestExists()
                        : new ApiException(HttpStatus.CONFLICT, "REQUEST_EXISTS",
                        "This user already sent you a friend request. Accept it instead.");
                case REJECTED -> friendship.reopen(me);
            }
        }

        events.publishEvent(new FriendEvents.RequestSent(friendship.getId(), userMapper.toStrangerView(me), target.getId()));
        return new FriendRequestResponse(
                friendship.getId(),
                TimeUtils.toInstant(friendship.getUpdatedAt()),
                userMapper.toStrangerView(target)
        );
    }

    @Transactional
    public PublicUserResponse accept(Long meId, Long requestId) {
        Friendship friendship = findIncomingPending(meId, requestId);
        friendship.accept();

        User requester = friendship.getRequester();
        User me = friendship.otherUser(requester.getId());
        events.publishEvent(new FriendEvents.RequestAccepted(userMapper.toFriendView(me), requester.getId(), requester.getUsername()));
        return userMapper.toFriendView(requester);
    }

    @Transactional
    public void reject(Long meId, Long requestId) {
        findIncomingPending(meId, requestId).reject();
    }

    @Transactional
    public void unfriend(Long meId, String username) {
        User other = userRepository.findByUsernameIgnoreCase(normalizeUsername(username))
                .orElseThrow(this::friendNotFound);
        Friendship friendship = friendshipRepository.findBetweenForUpdate(meId, other.getId())
                .filter(f -> f.getStatus() == FriendshipStatus.ACCEPTED)
                .orElseThrow(this::friendNotFound);

        User me = friendship.otherUser(other.getId());
        friendshipRepository.delete(friendship);
        events.publishEvent(new FriendEvents.FriendRemoved(meId, me.getUsername(), other.getId(), other.getUsername()));
    }

    @Transactional(readOnly = true)
    public List<PublicUserResponse> listFriends(Long meId) {
        return friendshipRepository.findAllOfUser(meId, FriendshipStatus.ACCEPTED).stream()
                .map(f -> userMapper.toFriendView(f.otherUser(meId)))
                .sorted(Comparator.comparing(PublicUserResponse::displayName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional(readOnly = true)
    public FriendRequestsResponse listRequests(Long meId) {
        List<Friendship> pending = friendshipRepository.findAllOfUser(meId, FriendshipStatus.PENDING).stream()
                .sorted(Comparator.comparing(Friendship::getUpdatedAt).reversed())
                .toList();

        List<FriendRequestResponse> incoming = pending.stream()
                .filter(f -> !f.isRequestedBy(meId))
                .map(f -> toRequestResponse(f, meId))
                .toList();
        List<FriendRequestResponse> outgoing = pending.stream()
                .filter(f -> f.isRequestedBy(meId))
                .map(f -> toRequestResponse(f, meId))
                .toList();
        return new FriendRequestsResponse(incoming, outgoing);
    }

    /** For other modules (chat, call): may these two users talk to each other? */
    @Transactional(readOnly = true)
    public boolean areFriends(Long userA, Long userB) {
        return friendshipRepository.findBetween(userA, userB)
                .map(f -> f.getStatus() == FriendshipStatus.ACCEPTED)
                .orElse(false);
    }

    private FriendRequestResponse toRequestResponse(Friendship friendship, Long meId) {
        return new FriendRequestResponse(
                friendship.getId(),
                TimeUtils.toInstant(friendship.getUpdatedAt()),
                userMapper.toStrangerView(friendship.otherUser(meId))
        );
    }

    /** A PENDING request that someone else sent to me; anything else looks like "not found". */
    private Friendship findIncomingPending(Long meId, Long requestId) {
        return friendshipRepository.findByIdForUpdate(requestId)
                .filter(f -> f.getStatus() == FriendshipStatus.PENDING)
                .filter(f -> f.involves(meId))
                .filter(f -> !f.isRequestedBy(meId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "REQUEST_NOT_FOUND", "Friend request was not found."));
    }

    private User resolveTarget(SendFriendRequestRequest request) {
        User target = request.username() != null && !request.username().isBlank()
                ? userRepository.findByUsernameIgnoreCase(normalizeUsername(request.username())).orElse(null)
                : userRepository.findById(request.targetUserId()).orElse(null);
        if (target == null || target.getAccountStatus() != AccountStatus.ACTIVE) {
            throw new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found.");
        }
        return target;
    }

    private User findActiveUser(Long userId) {
        return userRepository.findById(userId)
                .filter(u -> u.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found."));
    }

    private static String normalizeUsername(String username) {
        String value = username.trim();
        if (value.startsWith("@")) {
            value = value.substring(1);
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private ApiException requestExists() {
        return new ApiException(HttpStatus.CONFLICT, "REQUEST_EXISTS", "You already sent a friend request to this user.");
    }

    private ApiException friendNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "FRIEND_NOT_FOUND", "This user is not in your friend list.");
    }
}
