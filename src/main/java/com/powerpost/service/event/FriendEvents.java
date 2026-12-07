package com.powerpost.service.event;

import com.powerpost.dto.response.PublicUserResponse;

/**
 * Things that happened to a friendship. FriendService publishes them inside its transaction;
 * {@code FriendRealtimeNotifier} pushes them over WebSocket only after the transaction commits, so a
 * client is never told about a change that was rolled back.
 */
public final class FriendEvents {

    private FriendEvents() {
    }

    /** {@code requester} sent a friend request (row {@code requestId}) to user {@code targetId}. */
    public record RequestSent(Long requestId, PublicUserResponse requester, Long targetId) {
    }

    /** {@code accepter} accepted the request that {@code requesterId} had sent. */
    public record RequestAccepted(PublicUserResponse accepter, Long requesterId, String requesterUsername) {
    }

    /** {@code remover} unfriended {@code otherId}. */
    public record FriendRemoved(Long removerId, String removerUsername, Long otherId, String otherUsername) {
    }
}
