package com.mananivaas.common.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

/** Any row owned by a society. Repositories for subclasses must extend {@link TenantRepository}. */
@MappedSuperclass
public abstract class TenantEntity extends BaseEntity {

    @Column(name = "apartment_id", nullable = false, updatable = false)
    private UUID apartmentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    protected TenantEntity() {
    }

    protected TenantEntity(UUID apartmentId, UUID createdBy) {
        this.apartmentId = apartmentId;
        this.createdBy = createdBy;
    }

    public UUID getApartmentId() {
        return apartmentId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }
}
