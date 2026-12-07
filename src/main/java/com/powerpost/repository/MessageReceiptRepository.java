package com.powerpost.repository;

import com.powerpost.entity.MessageReceipt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface MessageReceiptRepository extends JpaRepository<MessageReceipt, MessageReceipt.Key> {

    /** Receipts of messages I sent, keyed by message id (for the sent/delivered/read tick). */
    @Query("select r from MessageReceipt r where r.messageId in :messageIds")
    List<MessageReceipt> findByMessageIds(@Param("messageIds") Collection<Long> messageIds);

    /** Messages in one conversation that I received and have not read yet. */
    @Query("""
            select r from MessageReceipt r join fetch r.message m join fetch m.sender
            where r.userId = :userId and m.conversation.id = :conversationId and r.readAt is null
            """)
    List<MessageReceipt> findUnread(@Param("userId") Long userId, @Param("conversationId") Long conversationId);

    /** Messages sent to me while I was offline. */
    @Query("""
            select r from MessageReceipt r join fetch r.message m join fetch m.sender join fetch m.conversation
            where r.userId = :userId and r.deliveredAt is null
            """)
    List<MessageReceipt> findUndelivered(@Param("userId") Long userId);

    /** [conversationId, unreadCount] for each of my conversations with unread messages. */
    @Query("""
            select r.message.conversation.id, count(r) from MessageReceipt r
            where r.userId = :userId and r.readAt is null
            group by r.message.conversation.id
            """)
    List<Object[]> countUnreadByConversation(@Param("userId") Long userId);
}
