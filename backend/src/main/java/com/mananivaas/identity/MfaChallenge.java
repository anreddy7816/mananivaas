package com.mananivaas.identity;

import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Second login step after a correct password: single use, short-lived, limited attempts. Stored hashed. */
@Entity
@Table(name = "mfa_challenges")
public class MfaChallenge extends BaseEntity {
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, updatable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected MfaChallenge() {
    }

    public MfaChallenge(UUID userId, String tokenHash, Instant expiresAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public boolean isUsable(Instant now) {
        return consumedAt == null && expiresAt.isAfter(now);
    }

    /** Counts a failed attempt; burns the challenge when the limit is reached. */
    public void fail(Instant now, int maxAttempts) {
        attempts++;
        if (attempts >= maxAttempts) {
            consumedAt = now;
        }
    }

    public void consume(Instant now) {
        consumedAt = now;
    }

    public UUID getUserId() { return userId; }
}
