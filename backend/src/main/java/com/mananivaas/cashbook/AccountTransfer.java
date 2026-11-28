package com.mananivaas.cashbook;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Movement between two society accounts (e.g. cash deposited to bank). Not income or expense. */
@Entity
@Immutable
@Table(name = "account_transfers")
public class AccountTransfer extends TenantEntity {

    @Column(name = "number", nullable = false)
    private String number;

    @Column(name = "from_account_id", nullable = false)
    private UUID fromAccountId;

    @Column(name = "to_account_id", nullable = false)
    private UUID toAccountId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "transfer_date", nullable = false)
    private LocalDate transferDate;

    @Column(name = "reference")
    private String reference;

    protected AccountTransfer() {
    }

    public AccountTransfer(UUID apartmentId, String number, UUID fromAccountId, UUID toAccountId, BigDecimal amount,
                           LocalDate transferDate, String reference, UUID createdBy) {
        super(apartmentId, createdBy);
        this.number = number;
        this.fromAccountId = fromAccountId;
        this.toAccountId = toAccountId;
        this.amount = amount;
        this.transferDate = transferDate;
        this.reference = reference;
    }

    public String getNumber() { return number; }
    public UUID getFromAccountId() { return fromAccountId; }
    public UUID getToAccountId() { return toAccountId; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getTransferDate() { return transferDate; }
    public String getReference() { return reference; }
}
