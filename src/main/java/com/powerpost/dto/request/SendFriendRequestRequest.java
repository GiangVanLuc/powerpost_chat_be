package com.powerpost.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Size;

/**
 * POST /friends/requests. The frontend sends {@code username}; the API spec also allows
 * {@code targetUserId}. Exactly one of them is needed.
 */
public record SendFriendRequestRequest(
        @Size(max = 50) String username,
        Long targetUserId
) {
    @AssertTrue(message = "Send either username or targetUserId.")
    public boolean isTargetGiven() {
        return (username != null && !username.isBlank()) || targetUserId != null;
    }
}
