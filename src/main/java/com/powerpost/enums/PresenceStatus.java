package com.powerpost.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/** Realtime status shown next to a user. Serialized as the lowercase value the frontend expects. */
public enum PresenceStatus {
    ONLINE("online"),
    OFFLINE("offline"),
    IN_CALL("in-call");

    private final String value;

    PresenceStatus(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }
}
