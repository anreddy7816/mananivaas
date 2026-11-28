package com.mananivaas.membership;

import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Occupancy of a flat by a membership, effective-dated. */
@Entity
@Table(name = "flat_members")
public class FlatMember extends TenantEntity {

    public enum Relationship { OWNER, TENANT, FAMILY }

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "membership_id", nullable = false, updatable = false)
    private UUID membershipId;

    @Enumerated(EnumType.STRING)
    @Column(name = "relationship", nullable = false)
    private Relationship relationship;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "billing_responsible", nullable = false)
    private boolean billingResponsible;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected FlatMember() {
    }

    public FlatMember(UUID apartmentId, UUID flatId, UUID membershipId, Relationship relationship,
                      LocalDate startDate, boolean billingResponsible, UUID createdBy) {
        super(apartmentId, createdBy);
        this.flatId = flatId;
        this.membershipId = membershipId;
        this.relationship = relationship;
        this.startDate = startDate;
        this.billingResponsible = billingResponsible;
    }

    public UUID getFlatId() { return flatId; }
    public UUID getMembershipId() { return membershipId; }
    public Relationship getRelationship() { return relationship; }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public boolean isBillingResponsible() { return billingResponsible; }
    public Long getVersion() { return version; }

    public void setEndDate(LocalDate endDate) { this.endDate = endDate; }
    public void setBillingResponsible(boolean billingResponsible) { this.billingResponsible = billingResponsible; }
}
