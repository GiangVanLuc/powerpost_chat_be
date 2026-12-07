package com.powerpost.util;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** Conversions for the UTC timestamps stored in MySQL. */
public final class TimeUtils {

    private TimeUtils() {
    }

    /**
     * Columns hold UTC wall-clock time without a zone. Converting to {@link Instant} makes JSON carry a
     * trailing "Z", so browsers do not mistake the value for local time.
     */
    public static Instant toInstant(LocalDateTime utcDateTime) {
        return utcDateTime == null ? null : utcDateTime.toInstant(ZoneOffset.UTC);
    }
}
