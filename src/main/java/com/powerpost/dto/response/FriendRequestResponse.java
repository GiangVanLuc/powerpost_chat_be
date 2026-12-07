package com.powerpost.dto.response;

import java.time.Instant;

/**
 * A pending friend request as shown in the Requests tab.
 *
 * @param id        the friendship row id, used by /friends/requests/{id}/accept and /reject
 * @param createdAt when the request was (re)sent
 * @param user      the other person: the sender for incoming requests, the receiver for outgoing ones
 */
public record FriendRequestResponse(Long id, Instant createdAt, PublicUserResponse user) {
}
