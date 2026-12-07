package com.powerpost.dto.response;

import com.powerpost.enums.PresenceStatus;

import java.time.Instant;

/**
 * One row of GET /users/search.
 *
 * @param relationship seen from the current user: {@code none}, {@code pending} (I sent a request),
 *                     {@code incoming} (they sent me a request) or {@code friends}
 */
public record UserSearchResult(
        Long id,
        String username,
        String displayName,
        String bio,
        String avatarUrl,
        PresenceStatus presence,
        Instant lastSeen,
        String relationship
) {
    public static UserSearchResult of(PublicUserResponse user, String relationship) {
        return new UserSearchResult(
                user.id(), user.username(), user.displayName(), user.bio(), user.avatarUrl(),
                user.presence(), user.lastSeen(), relationship
        );
    }
}
