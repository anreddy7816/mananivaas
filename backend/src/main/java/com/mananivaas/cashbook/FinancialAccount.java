package com.mananivaas.cashbook;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** A society bank or cash account. The opening balance is a migration baseline, never income. */
@Entity
@Table(name = "financial_accounts")
public class FinancialAccount extends TenantEntity {

    public enum Type { BANK, CASH, CLEARING }

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false)
    private Type type;

    @Column(name = "masked_details")
    private String maskedDetails;

    @Column(name = "opening_date", nullable = false, updatable = false)
    private LocalDate openingDate;

    @Column(name = "opening_balance", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal openingBalance;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected FinancialAccount() {
    }

    public FinancialAccount(UUID apartmentId, String name, Type type, String maskedDetails, LocalDate openingDate,
                            BigDecimal openingBalance, UUID createdBy) {
        super(apartmentId, createdBy);
        this.name = name;
        this.type = type;
        this.maskedDetails = maskedDetails;
        this.openingDate = openingDate;
        this.openingBalance = openingBalance;
    }

    public String getName() { return name; }
    public Type getType() { return type; }
    public String getMaskedDetails() { return maskedDetails; }
    public LocalDate getOpeningDate() { return openingDate; }
    public BigDecimal getOpeningBalance() { return openingBalance; }
    public boolean isActive() { return active; }
    public Long getVersion() { return version; }
}
