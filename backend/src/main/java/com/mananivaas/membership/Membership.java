package com.mananivaas.membership;

import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "memberships")
public class Membership extends TenantEntity {

    public enum Status { INVITED, ACTIVE, REVOKED }

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, updatable = false)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.INVITED;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Membership() {
    }

    public Membership(UUID apartmentId, UUID userId, Role role, UUID createdBy) {
        super(apartmentId, createdBy);
        this.userId = userId;
        this.role = role;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public UUID getUserId() { return userId; }
    public Role getRole() { return role; }
    public Status getStatus() { return status; }
    public Long getVersion() { return version; }

    public void setStatus(Status status) { this.status = status; }
}
