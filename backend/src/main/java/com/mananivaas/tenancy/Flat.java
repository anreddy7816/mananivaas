package com.mananivaas.tenancy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "flats")
public class Flat extends TenantEntity {

    @Column(name = "block_id")
    private UUID blockId;

    @Column(name = "flat_code", nullable = false)
    private String flatCode;

    @Column(name = "area_sqft", precision = 10, scale = 2)
    private BigDecimal areaSqft;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Flat() {
    }

    public Flat(UUID apartmentId, UUID blockId, String flatCode, BigDecimal areaSqft, UUID createdBy) {
        super(apartmentId, createdBy);
        this.blockId = blockId;
        this.flatCode = flatCode;
        this.areaSqft = areaSqft;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public UUID getBlockId() { return blockId; }
    public String getFlatCode() { return flatCode; }
    public BigDecimal getAreaSqft() { return areaSqft; }
    public boolean isActive() { return active; }
    public Long getVersion() { return version; }

    public void setAreaSqft(BigDecimal areaSqft) { this.areaSqft = areaSqft; }
    public void setActive(boolean active) { this.active = active; }
}
