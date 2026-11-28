package com.mananivaas.tenancy;

import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** The tenant (a society / residents' welfare association). */
@Entity
@Table(name = "apartments")
public class Apartment extends BaseEntity {

    public enum Status { ACTIVE, SUSPENDED }

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "code", nullable = false, updatable = false)
    private String code;

    @Column(name = "address")
    private String address;

    @Column(name = "timezone", nullable = false)
    private String timezone = "Asia/Kolkata";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.ACTIVE;

    @Column(name = "default_locale", nullable = false)
    private String defaultLocale = "en-IN";

    /** When true, the person who recorded a manual payment cannot also confirm it. */
    @Column(name = "payment_maker_checker", nullable = false)
    private boolean paymentMakerChecker = false;

    /** When true, the person who created or submitted an expense cannot approve it. */
    @Column(name = "expense_maker_checker", nullable = false)
    private boolean expenseMakerChecker = true;

    /** Scheduled due/overdue reminders (off by default). Offsets are days relative to the due date. */
    @Column(name = "reminders_enabled", nullable = false)
    private boolean remindersEnabled = false;

    @Column(name = "reminder_offsets", nullable = false)
    private String reminderOffsets = "-3,3,10";

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Apartment() {
    }

    public Apartment(String name, String code, String address, String defaultLocale, UUID createdBy) {
        this.name = name;
        this.code = code;
        this.address = address;
        if (defaultLocale != null) {
            this.defaultLocale = defaultLocale;
        }
        this.createdBy = createdBy;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public String getName() { return name; }
    public String getCode() { return code; }
    public String getAddress() { return address; }
    public String getTimezone() { return timezone; }
    public Status getStatus() { return status; }
    public String getDefaultLocale() { return defaultLocale; }
    public Long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }

    public void setName(String name) { this.name = name; }
    public void setAddress(String address) { this.address = address; }
    public void setDefaultLocale(String defaultLocale) { this.defaultLocale = defaultLocale; }
    public void setStatus(Status status) { this.status = status; }
    public boolean isPaymentMakerChecker() { return paymentMakerChecker; }
    public void setPaymentMakerChecker(boolean v) { this.paymentMakerChecker = v; }
    public boolean isExpenseMakerChecker() { return expenseMakerChecker; }
    public void setExpenseMakerChecker(boolean v) { this.expenseMakerChecker = v; }
    public boolean isRemindersEnabled() { return remindersEnabled; }
    public void setRemindersEnabled(boolean v) { this.remindersEnabled = v; }
    public String getReminderOffsets() { return reminderOffsets; }
    public void setReminderOffsets(String v) { this.reminderOffsets = v; }
}
