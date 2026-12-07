package com.powerpost.enums;

/**
 * Call state machine (report, figure 3.4).
 * Active: RINGING -> CONNECTING -> CONNECTED. Final: REJECTED, MISSED, FAILED, ENDED.
 */
public enum CallStatus {
    RINGING,
    CONNECTING,
    CONNECTED,
    REJECTED,
    MISSED,
    FAILED,
    ENDED;

    public boolean isFinal() {
        return this == REJECTED || this == MISSED || this == FAILED || this == ENDED;
    }
}
