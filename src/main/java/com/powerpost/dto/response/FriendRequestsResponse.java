package com.powerpost.dto.response;

import java.util.List;

/** GET /friends/requests: requests other people sent me, and requests I sent. Newest first. */
public record FriendRequestsResponse(List<FriendRequestResponse> incoming, List<FriendRequestResponse> outgoing) {
}
