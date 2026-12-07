package com.powerpost.entity;

import com.powerpost.enums.CallMedia;
import com.powerpost.enums.CallStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** History row of one call. Live state is kept in memory by {@code ActiveCallRegistry}. */
@Entity
@Table(name = "call_sessions")
public class CallSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "call_uuid", nullable = false, length = 36, updatable = false)
    private String callUuid;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "caller_id", nullable = false, updatable = false)
    private User caller;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receiver_id", nullable = false, updatable = false)
    private User receiver;

    @Enumerated(EnumType.STRING)
    @Column(name = "call_type", nullable = false, length = 10)
    private CallMedia callType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private CallStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private LocalDateTime startedAt;

    @Column(name = "answered_at")
    private LocalDateTime answeredAt;

    @Column(name = "connected_at")
    private LocalDateTime connectedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "end_reason", length = 40)
    private String endReason;

    @Column(name = "duration_seconds", nullable = false)
    private int durationSeconds;

    protected CallSession() {
    }

    public CallSession(String callUuid, User caller, User receiver, CallMedia callType) {
        this.callUuid = callUuid;
        this.caller = caller;
        this.receiver = receiver;
        this.callType = callType;
        this.status = CallStatus.RINGING;
        this.startedAt = now();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    public void answered() {
        status = CallStatus.CONNECTING;
        answeredAt = now();
    }

    public void connected() {
        status = CallStatus.CONNECTED;
        connectedAt = now();
    }

    public void finish(CallStatus finalStatus, String reason) {
        status = finalStatus;
        endReason = reason;
        endedAt = now();
        if (connectedAt != null) {
            durationSeconds = (int) Math.max(0, Duration.between(connectedAt, endedAt).getSeconds());
        }
    }

    public Long getId() {
        return id;
    }

    public String getCallUuid() {
        return callUuid;
    }

    public User getCaller() {
        return caller;
    }

    public User getReceiver() {
        return receiver;
    }

    public CallMedia getCallType() {
        return callType;
    }

    public CallStatus getStatus() {
        return status;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public LocalDateTime getConnectedAt() {
        return connectedAt;
    }

    public LocalDateTime getEndedAt() {
        return endedAt;
    }

    public String getEndReason() {
        return endReason;
    }

    public int getDurationSeconds() {
        return durationSeconds;
    }
}
