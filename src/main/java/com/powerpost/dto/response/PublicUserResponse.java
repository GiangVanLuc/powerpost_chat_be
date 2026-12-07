package com.powerpost.dto.response;

import com.powerpost.enums.PresenceStatus;

import java.time.Instant;

/**
 * What one user may see about another user. No email, no account status.
 * {@code presence} and {@code lastSeen} are only filled in for friends; for anyone else they are null.
 */
public record PublicUserResponse(
        Long id,
        String username,
        String displayName,
        String bio,
        String avatarUrl,
        PresenceStatus presence,
        Instant lastSeen
) {
}
