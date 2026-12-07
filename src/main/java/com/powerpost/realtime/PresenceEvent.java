package com.powerpost.realtime;

import com.powerpost.enums.PresenceStatus;

import java.time.Instant;

/** Data of the {@code presence} WebSocket event. {@code lastSeen} is only set when OFFLINE. */
public record PresenceEvent(Long userId, String username, PresenceStatus presence, Instant lastSeen) {
}
