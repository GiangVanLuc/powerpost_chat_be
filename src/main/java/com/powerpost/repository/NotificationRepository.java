package com.powerpost.repository;

import com.powerpost.entity.Notification;
import com.powerpost.enums.NotificationType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    @Query("""
            select n from Notification n
            left join fetch n.actor
            left join fetch n.friendship f
            left join fetch f.requester
            where n.recipient.id = :userId
            order by n.createdAt desc, n.id desc
            """)
    List<Notification> findRecent(@Param("userId") Long userId, Pageable pageable);

    @Query("select n from Notification n where n.id = :id and n.recipient.id = :userId")
    Optional<Notification> findOwned(@Param("id") Long id, @Param("userId") Long userId);

    @Query("""
            select n from Notification n
            where n.recipient.id = :recipientId and n.type = :type and n.friendship.id = :friendshipId
            """)
    List<Notification> findForFriendship(
            @Param("recipientId") Long recipientId,
            @Param("type") NotificationType type,
            @Param("friendshipId") Long friendshipId
    );

    @Modifying
    @Query("update Notification n set n.readAt = :now where n.recipient.id = :userId and n.readAt is null")
    int markAllRead(@Param("userId") Long userId, @Param("now") LocalDateTime now);
}
