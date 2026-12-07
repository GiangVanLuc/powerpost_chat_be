package com.powerpost.repository;

import com.powerpost.entity.Friendship;
import com.powerpost.enums.FriendshipStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FriendshipRepository extends JpaRepository<Friendship, Long> {

    @Query("select f from Friendship f where f.userLow.id = :lowId and f.userHigh.id = :highId")
    Optional<Friendship> findPair(@Param("lowId") Long lowId, @Param("highId") Long highId);

    /** Same as {@link #findPair} but locks the row (SELECT ... FOR UPDATE) until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from Friendship f where f.userLow.id = :lowId and f.userHigh.id = :highId")
    Optional<Friendship> findPairForUpdate(@Param("lowId") Long lowId, @Param("highId") Long highId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from Friendship f where f.id = :id")
    Optional<Friendship> findByIdForUpdate(@Param("id") Long id);

    /** Every relationship of a user in one state, with both users loaded in the same query. */
    @Query("""
            select f from Friendship f
            join fetch f.userLow
            join fetch f.userHigh
            where (f.userLow.id = :userId or f.userHigh.id = :userId)
              and f.status = :status
            """)
    List<Friendship> findAllOfUser(@Param("userId") Long userId, @Param("status") FriendshipStatus status);

    /** Relationships (any state) between one user and a set of other users, used to label search results. */
    @Query("""
            select f from Friendship f
            where (f.userLow.id = :userId and f.userHigh.id in :otherIds)
               or (f.userHigh.id = :userId and f.userLow.id in :otherIds)
            """)
    List<Friendship> findAllBetween(@Param("userId") Long userId, @Param("otherIds") Collection<Long> otherIds);

    @Query("""
            select case when f.userLow.id = :userId then f.userHigh.id else f.userLow.id end
            from Friendship f
            where (f.userLow.id = :userId or f.userHigh.id = :userId)
              and f.status = com.powerpost.enums.FriendshipStatus.ACCEPTED
            """)
    List<Long> findFriendIds(@Param("userId") Long userId);

    default Optional<Friendship> findBetween(Long userA, Long userB) {
        return findPair(Math.min(userA, userB), Math.max(userA, userB));
    }

    default Optional<Friendship> findBetweenForUpdate(Long userA, Long userB) {
        return findPairForUpdate(Math.min(userA, userB), Math.max(userA, userB));
    }
}
