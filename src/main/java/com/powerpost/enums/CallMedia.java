package com.powerpost.enums;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/** Stored as VOICE / VIDEO, sent to the browser as "voice" / "video". */
public enum CallMedia {
    VOICE,
    VIDEO;

    @JsonValue
    public String json() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses "voice" / "video" (any case); null for anything else. */
    public static CallMedia parse(String value) {
        if (value == null) {
            return null;
        }
        for (CallMedia media : values()) {
            if (media.name().equalsIgnoreCase(value.trim())) {
                return media;
            }
        }
        return null;
    }
}
