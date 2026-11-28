package com.mananivaas.identity;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Users are platform-level, not tenant-owned, so a plain JpaRepository is acceptable here. */
public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmail(String email);

    Optional<User> findByMobile(String mobile);

    boolean existsByPlatformRole(String platformRole);
}
