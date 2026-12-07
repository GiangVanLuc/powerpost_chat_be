package com.powerpost.repository;

import com.powerpost.entity.ConversationMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ConversationMemberRepository extends JpaRepository<ConversationMember, ConversationMember.Key> {

    /** The other member of each of my conversations, with the user loaded. */
    @Query("""
            select other from ConversationMember other
            join fetch other.user
            where other.userId <> :userId
              and other.conversationId in (
                  select mine.conversationId from ConversationMember mine where mine.userId = :userId)
            """)
    List<ConversationMember> findPeersOf(@Param("userId") Long userId);
}
