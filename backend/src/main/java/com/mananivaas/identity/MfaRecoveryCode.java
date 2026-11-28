package com.mananivaas.identity;

import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** One-time recovery code, stored as a SHA-256 hash. */
@Entity
@Table(name = "mfa_recovery_codes")
public class MfaRecoveryCode extends BaseEntity {
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "code_hash", nullable = false, updatable = false)
    private String codeHash;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected MfaRecoveryCode() {
    }

    public MfaRecoveryCode(UUID userId, String codeHash) {
        this.userId = userId;
        this.codeHash = codeHash;
    }

    public void use(Instant at) {
        this.usedAt = at;
    }

    public Instant getUsedAt() { return usedAt; }
}
