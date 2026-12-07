package com.powerpost.entity;

import com.powerpost.enums.FriendshipStatus;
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
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * One row per pair of users, whoever asked first.
 *
 * <p>The pair is stored in canonical order: {@code userLow} always has the smaller id. Together with
 * the UNIQUE(user_low_id, user_high_id) constraint this makes "A asks B" and "B asks A" hit the same
 * row, so two crossing requests can never create two relationships.
 */
@Entity
@Table(
        name = "friendships",
        uniqueConstraints = @UniqueConstraint(name = "uq_friendships_pair", columnNames = {"user_low_id", "user_high_id"})
)
public class Friendship {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_low_id", nullable = false, updatable = false)
    private User userLow;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_high_id", nullable = false, updatable = false)
    private User userHigh;

    /** Who sent the current request. Changes if a rejected request is sent again by the other user. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requester_id", nullable = false)
    private User requester;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private FriendshipStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected Friendship() {
        // JPA needs a no-argument constructor.
    }

    private Friendship(User userLow, User userHigh, User requester) {
        this.userLow = userLow;
        this.userHigh = userHigh;
        this.requester = requester;
        this.status = FriendshipStatus.PENDING;
    }

    /** Creates a pending request from {@code requester} to {@code target}, ordering the pair by id. */
    public static Friendship request(User requester, User target) {
        boolean requesterIsLow = requester.getId() < target.getId();
        return new Friendship(
                requesterIsLow ? requester : target,
                requesterIsLow ? target : requester,
                requester
        );
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public boolean involves(Long userId) {
        return userLow.getId().equals(userId) || userHigh.getId().equals(userId);
    }

    public boolean isRequestedBy(Long userId) {
        return requester.getId().equals(userId);
    }

    /** The user on the other side of the pair from {@code userId}. */
    public User otherUser(Long userId) {
        return userLow.getId().equals(userId) ? userHigh : userLow;
    }

    public void accept() {
        status = FriendshipStatus.ACCEPTED;
    }

    public void reject() {
        status = FriendshipStatus.REJECTED;
    }

    /** Turns a rejected row back into a pending request sent by {@code newRequester}. */
    public void reopen(User newRequester) {
        requester = newRequester;
        status = FriendshipStatus.PENDING;
        updatedAt = LocalDateTime.now(ZoneOffset.UTC);
    }

    public Long getId() {
        return id;
    }

    public User getUserLow() {
        return userLow;
    }

    public User getUserHigh() {
        return userHigh;
    }

    public User getRequester() {
        return requester;
    }

    public FriendshipStatus getStatus() {
        return status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
