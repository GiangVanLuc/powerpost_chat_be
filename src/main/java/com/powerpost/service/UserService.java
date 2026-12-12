package com.powerpost.service;

import com.powerpost.dto.request.UpdateProfileRequest;
import com.powerpost.dto.response.PublicUserResponse;
import com.powerpost.dto.response.UserResponse;
import com.powerpost.dto.response.UserSearchResult;
import com.powerpost.entity.Friendship;
import com.powerpost.entity.User;
import com.powerpost.enums.AccountStatus;
import com.powerpost.enums.FriendshipStatus;
import com.powerpost.mapper.UserMapper;
import com.powerpost.repository.FriendshipRepository;
import com.powerpost.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class UserService {

    static final int SEARCH_LIMIT = 20;
    static final int SEARCH_MAX_LENGTH = 50;

    private final UserRepository userRepository;
    private final FriendshipRepository friendshipRepository;
    private final UserMapper userMapper;

    public UserService(UserRepository userRepository, FriendshipRepository friendshipRepository, UserMapper userMapper) {
        this.userRepository = userRepository;
        this.friendshipRepository = friendshipRepository;
        this.userMapper = userMapper;
    }

    /**
     * Finds people by username or display name for the "Add friend" dialog. Each result says how the
     * caller is related to that person, so the UI can show Add / Pending / Accept / Friends.
     */
    @Transactional(readOnly = true)
    public List<UserSearchResult> search(Long meId, String query) {
        String term = query == null ? "" : query.trim();
        if (term.startsWith("@")) {
            term = term.substring(1);
        }
        term = term.toLowerCase(Locale.ROOT);
        if (term.isEmpty()) {
            return List.of();
        }
        if (term.length() > SEARCH_MAX_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Search text must be at most " + SEARCH_MAX_LENGTH + " characters.");
        }

        List<User> users = userRepository.search(meId, "%" + escapeLike(term) + "%", PageRequest.of(0, SEARCH_LIMIT));
        if (users.isEmpty()) {
            return List.of();
        }

        Map<Long, String> relationships = new HashMap<>();
        List<Long> ids = users.stream().map(User::getId).toList();
        for (Friendship friendship : friendshipRepository.findAllBetween(meId, ids)) {
            relationships.put(friendship.otherUser(meId).getId(), relationship(friendship, meId));
        }

        return users.stream()
                .map(user -> {
                    String relationship = relationships.getOrDefault(user.getId(), "none");
                    PublicUserResponse view = userMapper.toPublic(user, relationship.equals("friends"));
                    return UserSearchResult.of(view, relationship);
                })
                .toList();
    }

    /** Public profile of any active user; presence is only shown to friends. */
    @Transactional(readOnly = true)
    public PublicUserResponse getPublicUser(Long meId, Long userId) {
        User user = userRepository.findById(userId)
                .filter(u -> u.getAccountStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found."));
        boolean friends = user.getId().equals(meId) || friendshipRepository.findBetween(meId, userId)
                .map(f -> f.getStatus() == FriendshipStatus.ACCEPTED)
                .orElse(false);
        return userMapper.toPublic(user, friends);
    }

    private static String relationship(Friendship friendship, Long meId) {
        return switch (friendship.getStatus()) {
            case ACCEPTED -> "friends";
            case PENDING -> friendship.isRequestedBy(meId) ? "pending" : "incoming";
            case REJECTED -> "none";
        };
    }

    /** Makes %, _ and \ match themselves in a LIKE pattern that uses \ as the escape character. */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Transactional(readOnly = true)
    public UserResponse getMe(Long userId) {
        return UserResponse.from(findUser(userId));
    }

    @Transactional
    public UserResponse updateMe(Long userId, UpdateProfileRequest request) {
        User user = findUser(userId);

        String displayName = user.getDisplayName();
        if (request.displayName() != null) {
            displayName = request.displayName().trim();
            if (displayName.isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Display name cannot be empty.");
            }
        }

        String bio = request.bio() == null ? user.getBio() : request.bio().trim();
        if (bio != null && bio.isEmpty()) {
            bio = null;
        }
        String avatarUrl = user.getAvatarUrl();
        if (request.avatarUrl() != null) {
            avatarUrl = request.avatarUrl().trim();
            if (!avatarUrl.isEmpty() && !avatarUrl.matches("(?i)^https?://\\S+$") && !AvatarService.isOwnAvatarUrl(avatarUrl)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Avatar URL must start with http:// or https://.");
            }
        }

        user.updateProfile(displayName, bio, avatarUrl == null || avatarUrl.isEmpty() ? null : avatarUrl);
        return UserResponse.from(user);
    }

    private User findUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User was not found."));
    }
}
