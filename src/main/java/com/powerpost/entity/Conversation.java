package com.powerpost.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * A 1-1 conversation. {@code directKey} = "lowId:highId" of the two members, and is UNIQUE, so two
 * users always share exactly one conversation even if both send their first message at the same time.
 */
@Entity
@Table(name = "conversations")
public class Conversation {

    public static final String TYPE_DIRECT = "DIRECT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "type", nullable = false, length = 20)
    private String type = TYPE_DIRECT;

    @Column(name = "direct_key", nullable = false, length = 60)
    private String directKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected Conversation() {
    }

    public Conversation(String directKey) {
        this.directKey = directKey;
    }

    public static String directKey(Long userA, Long userB) {
        return Math.min(userA, userB) + ":" + Math.max(userA, userB);
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now(ZoneOffset.UTC);
        }
    }

    public Long getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getDirectKey() {
        return directKey;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
