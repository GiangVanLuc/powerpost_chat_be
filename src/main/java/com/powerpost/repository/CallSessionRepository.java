package com.powerpost.repository;

import com.powerpost.entity.CallSession;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface CallSessionRepository extends JpaRepository<CallSession, Long> {

    Optional<CallSession> findByCallUuid(String callUuid);

    @Query("""
            select c from CallSession c join fetch c.caller join fetch c.receiver
            where c.caller.id = :userId or c.receiver.id = :userId
            order by c.startedAt desc, c.id desc
            """)
    List<CallSession> findHistory(@Param("userId") Long userId, Pageable pageable);

    /** Calls left active by a server stop can never finish; close them on startup. */
    @Modifying
    @Query("""
            update CallSession c set c.status = com.powerpost.enums.CallStatus.FAILED,
                   c.endReason = 'SERVER_RESTART', c.endedAt = :now
            where c.status in (com.powerpost.enums.CallStatus.RINGING,
                               com.powerpost.enums.CallStatus.CONNECTING,
                               com.powerpost.enums.CallStatus.CONNECTED)
            """)
    int closeAbandoned(@Param("now") LocalDateTime now);
}
