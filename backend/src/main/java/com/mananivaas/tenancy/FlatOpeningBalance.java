package com.mananivaas.tenancy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * Arrears migrated from the society's previous books. Immutable; kept separate from monthly billing
 * and converted into distinct ARREARS invoices by the billing module (M2).
 */
@Entity
@Table(name = "flat_opening_balances")
public class FlatOpeningBalance extends TenantEntity {

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "as_of_date", nullable = false, updatable = false)
    private LocalDate asOfDate;

    @Column(name = "source", nullable = false, updatable = false)
    private String source;

    @Column(name = "import_id", updatable = false)
    private UUID importId;

    protected FlatOpeningBalance() {
    }

    public FlatOpeningBalance(UUID apartmentId, UUID flatId, BigDecimal amount, LocalDate asOfDate, String source,
                              UUID importId, UUID createdBy) {
        super(apartmentId, createdBy);
        this.flatId = flatId;
        this.amount = amount;
        this.asOfDate = asOfDate;
        this.source = source;
        this.importId = importId;
    }

    public UUID getFlatId() { return flatId; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getAsOfDate() { return asOfDate; }
    public String getSource() { return source; }
}
