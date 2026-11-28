package com.mananivaas.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.money.Money;
import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * Effective-dated maintenance rule. Rules are never edited: a new rule closes the previous one.
 * Each invoice keeps a snapshot of the rule it was computed from.
 */
@Entity
@Table(name = "billing_rules")
public class BillingRule extends TenantEntity {

    public enum Calculation { FIXED, AREA }

    @Enumerated(EnumType.STRING)
    @Column(name = "calculation", nullable = false, updatable = false)
    private Calculation calculation;

    @Column(name = "amount", updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "rate_per_sqft", updatable = false, precision = 12, scale = 4)
    private BigDecimal ratePerSqft;

    @Column(name = "due_day", nullable = false, updatable = false)
    private short dueDay;

    @Column(name = "late_fee_enabled", nullable = false, updatable = false)
    private boolean lateFeeEnabled = false;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    /** The only mutable field: set once when a newer rule supersedes this one. */
    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Column(name = "rule_version", nullable = false, updatable = false)
    private int ruleVersion;

    protected BillingRule() {
    }

    public BillingRule(UUID apartmentId, Calculation calculation, BigDecimal amount, BigDecimal ratePerSqft, int dueDay,
                       LocalDate effectiveFrom, int ruleVersion, UUID createdBy) {
        super(apartmentId, createdBy);
        this.calculation = calculation;
        this.amount = amount;
        this.ratePerSqft = ratePerSqft;
        this.dueDay = (short) dueDay;
        this.effectiveFrom = effectiveFrom;
        this.ruleVersion = ruleVersion;
    }

    public boolean covers(LocalDate period) {
        return !effectiveFrom.isAfter(period) && (effectiveTo == null || !effectiveTo.isBefore(period));
    }

    /** @return the charge for a flat, or null when an AREA rule meets a flat without area. */
    public BigDecimal chargeFor(BigDecimal areaSqft) {
        if (calculation == Calculation.FIXED) {
            return amount;
        }
        return areaSqft == null ? null : Money.round(areaSqft.multiply(ratePerSqft));
    }

    public void closeAt(LocalDate to) {
        this.effectiveTo = to;
    }

    public Calculation getCalculation() { return calculation; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getRatePerSqft() { return ratePerSqft; }
    public int getDueDay() { return dueDay; }
    public boolean isLateFeeEnabled() { return lateFeeEnabled; }
    public LocalDate getEffectiveFrom() { return effectiveFrom; }
    public LocalDate getEffectiveTo() { return effectiveTo; }
    public int getRuleVersion() { return ruleVersion; }
}
