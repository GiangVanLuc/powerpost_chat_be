package com.powerpost.repository;

import com.powerpost.entity.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsernameIgnoreCase(String username);

    Optional<User> findByEmailIgnoreCase(String email);

    Optional<User> findByUsernameIgnoreCaseOrEmailIgnoreCase(String username, String email);

    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByEmailIgnoreCase(String email);

    /**
     * Active users (other than {@code excludeId}) whose username or display name contains the pattern.
     * The caller must escape %, _ and \ in the search text, because they are LIKE wildcards.
     */
    @Query("""
            select u from User u
            where u.id <> :excludeId
              and u.accountStatus = com.powerpost.enums.AccountStatus.ACTIVE
              and (lower(u.username) like :pattern escape '\\'
                   or lower(u.displayName) like :pattern escape '\\')
            order by u.username
            """)
    List<User> search(@Param("excludeId") Long excludeId, @Param("pattern") String pattern, Pageable pageable);
}
