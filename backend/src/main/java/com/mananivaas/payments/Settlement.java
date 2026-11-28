package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A provider payout to the society's bank account. Recorded (with cashbook movements) only when
 * {@code net = gross - fees - refunds} and every line maps to a known, not yet settled capture or
 * refund; otherwise kept as DISCREPANCY with the issues listed and no money moved.
 */
@Entity
@Table(name = "settlements")
public class Settlement extends TenantEntity {

    public enum Status { RECORDED, DISCREPANCY }

    @Column(name = "gateway_account_id", nullable = false, updatable = false)
    private UUID gatewayAccountId;

    @Column(name = "provider", nullable = false, updatable = false)
    private String provider;

    @Column(name = "external_settlement_id", nullable = false, updatable = false)
    private String externalSettlementId;

    @Column(name = "gross", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal gross;

    @Column(name = "fees", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal fees;

    @Column(name = "refunds", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal refunds;

    @Column(name = "net", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal net;

    @Column(name = "settled_on", nullable = false, updatable = false)
    private LocalDate settledOn;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "issues", nullable = false)
    private List<String> issues;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Settlement() {
    }

    public Settlement(UUID apartmentId, UUID gatewayAccountId, String provider, String externalSettlementId, BigDecimal gross,
                      BigDecimal fees, BigDecimal refunds, BigDecimal net, LocalDate settledOn, UUID accountId) {
        super(apartmentId, null);
        this.gatewayAccountId = gatewayAccountId;
        this.provider = provider;
        this.externalSettlementId = externalSettlementId;
        this.gross = gross;
        this.fees = fees;
        this.refunds = refunds;
        this.net = net;
        this.settledOn = settledOn;
        this.accountId = accountId;
        this.status = Status.DISCREPANCY;
        this.issues = List.of();
    }

    public void setOutcome(Status status, List<String> issues) {
        this.status = status;
        this.issues = List.copyOf(issues);
    }

    public UUID getGatewayAccountId() { return gatewayAccountId; }
    public String getProvider() { return provider; }
    public String getExternalSettlementId() { return externalSettlementId; }
    public BigDecimal getGross() { return gross; }
    public BigDecimal getFees() { return fees; }
    public BigDecimal getRefunds() { return refunds; }
    public BigDecimal getNet() { return net; }
    public LocalDate getSettledOn() { return settledOn; }
    public UUID getAccountId() { return accountId; }
    public Status getStatus() { return status; }
    public List<String> getIssues() { return issues; }
}
