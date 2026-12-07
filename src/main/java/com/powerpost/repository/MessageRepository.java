package com.powerpost.repository;

import com.powerpost.entity.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MessageRepository extends JpaRepository<Message, Long> {

    @Query("select m from Message m join fetch m.sender where m.sender.id = :senderId and m.clientMessageId = :clientId")
    Optional<Message> findBySenderAndClientId(@Param("senderId") Long senderId, @Param("clientId") String clientId);

    /** Newest first; the caller reverses the page for display. */
    @Query("""
            select m from Message m join fetch m.sender
            where m.conversation.id = :conversationId
              and (:beforeId is null or m.id < :beforeId)
            order by m.id desc
            """)
    List<Message> findPage(@Param("conversationId") Long conversationId, @Param("beforeId") Long beforeId, Pageable pageable);

    /** The latest message of each conversation. */
    @Query("""
            select m from Message m join fetch m.sender
            where m.id in (select max(m2.id) from Message m2 where m2.conversation.id in :conversationIds
                           group by m2.conversation.id)
            """)
    List<Message> findLastMessages(@Param("conversationIds") Collection<Long> conversationIds);
}
