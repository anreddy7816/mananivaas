package com.mananivaas.identity;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import jakarta.persistence.LockModeType;

public interface MfaChallengeRepository extends JpaRepository<MfaChallenge, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MfaChallenge> findByTokenHash(String tokenHash);
}
