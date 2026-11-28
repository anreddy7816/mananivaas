package com.mananivaas.payments;

import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Trusted mapping of a provider merchant (or sub-merchant) to one society. Webhooks resolve their
 * tenant only through this table. Captures land in the clearing account and settle to the
 * settlement (bank) account. Secrets are referenced, never stored.
 */
@Entity
@Table(name = "gateway_accounts")
public class GatewayAccount extends TenantEntity {

    public enum Status { PENDING_VERIFICATION, ACTIVE, SUSPENDED }

    @Column(name = "provider", nullable = false, updatable = false)
    private String provider;

    @Column(name = "merchant_ref", nullable = false, updatable = false)
    private String merchantRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    @Column(name = "clearing_account_id", nullable = false, updatable = false)
    private UUID clearingAccountId;

    @Column(name = "settlement_account_id", nullable = false, updatable = false)
    private UUID settlementAccountId;

    @Column(name = "secret_ref")
    private String secretRef;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @Column(name = "verified_at")
    private java.time.Instant verifiedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected GatewayAccount() {
    }

    public GatewayAccount(UUID apartmentId, String provider, String merchantRef, Status status, UUID clearingAccountId,
                          UUID settlementAccountId, UUID createdBy) {
        super(apartmentId, createdBy);
        this.provider = provider;
        this.merchantRef = merchantRef;
        this.status = status;
        this.clearingAccountId = clearingAccountId;
        this.settlementAccountId = settlementAccountId;
    }

    public void setStatus(Status status) { this.status = status; }

    public void setSecretRef(String secretRef) { this.secretRef = secretRef; }

    /** Platform verified KYC and direct settlement to the society's own bank account (spec §7). */
    public void activate(UUID by, java.time.Instant at) {
        this.status = Status.ACTIVE;
        this.verifiedBy = by;
        this.verifiedAt = at;
    }

    public UUID getVerifiedBy() { return verifiedBy; }
    public java.time.Instant getVerifiedAt() { return verifiedAt; }

    public String getProvider() { return provider; }
    public String getMerchantRef() { return merchantRef; }
    public Status getStatus() { return status; }
    public UUID getClearingAccountId() { return clearingAccountId; }
    public UUID getSettlementAccountId() { return settlementAccountId; }
    public String getSecretRef() { return secretRef; }
    public Long getVersion() { return version; }
}
