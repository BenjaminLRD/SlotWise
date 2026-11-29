package com.slotwise.identity;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** @param email must already be normalized */
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByIdAndStatus(UUID id, UserStatus status);

    /** The password hash of an ACTIVE account; empty when the user is missing or disabled. One primary-key lookup. */
    @Query("select u.passwordHash from User u where u.id = :id and u.status = com.slotwise.identity.UserStatus.ACTIVE")
    Optional<String> findPasswordHashOfActive(@Param("id") UUID id);
}
