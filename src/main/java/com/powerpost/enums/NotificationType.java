package com.powerpost.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/** Values match NotificationItem's {@code type} prop in the design system. */
public enum NotificationType {
    FRIEND_REQUEST("friend-request"),
    REQUEST_ACCEPTED("request-accepted"),
    MISSED_CALL("missed-call"),
    MESSAGE("message");

    private final String json;

    NotificationType(String json) {
        this.json = json;
    }

    @JsonValue
    public String json() {
        return json;
    }
}
