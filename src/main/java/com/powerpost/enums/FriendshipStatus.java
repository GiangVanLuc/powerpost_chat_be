package com.powerpost.enums;

/** State of the single row that links two users in the friendships table. */
public enum FriendshipStatus {
    /** The requester is waiting for the other user to answer. */
    PENDING,
    /** Both users are friends. */
    ACCEPTED,
    /** The receiver declined; the requester may send a new request later. */
    REJECTED
}
