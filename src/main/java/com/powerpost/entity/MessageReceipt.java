package com.powerpost.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/** Delivery state of one message for one recipient: sent (both null) -> delivered -> read. */
@Entity
@Table(name = "message_receipts")
@IdClass(MessageReceipt.Key.class)
public class MessageReceipt {

    @Id
    @Column(name = "message_id", nullable = false, updatable = false)
    private Long messageId;

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "message_id", nullable = false, insertable = false, updatable = false)
    private Message message;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    protected MessageReceipt() {
    }

    public MessageReceipt(Long messageId, Long userId) {
        this.messageId = messageId;
        this.userId = userId;
    }

    /** Returns true if this call changed the state. */
    public boolean markDelivered() {
        if (deliveredAt != null) {
            return false;
        }
        deliveredAt = LocalDateTime.now(ZoneOffset.UTC);
        return true;
    }

    /** Returns true if this call changed the state. */
    public boolean markRead() {
        if (readAt != null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (deliveredAt == null) {
            deliveredAt = now;
        }
        readAt = now;
        return true;
    }

    public Long getMessageId() {
        return messageId;
    }

    public Long getUserId() {
        return userId;
    }

    public Message getMessage() {
        return message;
    }

    public LocalDateTime getDeliveredAt() {
        return deliveredAt;
    }

    public LocalDateTime getReadAt() {
        return readAt;
    }

    public static class Key implements Serializable {
        private Long messageId;
        private Long userId;

        public Key() {
        }

        public Key(Long messageId, Long userId) {
            this.messageId = messageId;
            this.userId = userId;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(messageId, k.messageId) && Objects.equals(userId, k.userId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(messageId, userId);
        }
    }
}
