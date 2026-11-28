package com.mananivaas.identity;

import java.time.Instant;

import com.mananivaas.common.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** A person. Platform-level (not tenant-owned); society roles live in memberships. */
@Entity
@Table(name = "users")
public class User extends BaseEntity {

    public enum Status { INVITED, ACTIVE, DISABLED }

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(name = "email")
    private String email;

    @Column(name = "mobile")
    private String mobile;

    @Column(name = "password_hash")
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.INVITED;

    @Column(name = "locale", nullable = false)
    private String locale = "en-IN";

    /** Opt-out of payment reminder email (spec §2); security email is always sent. */
    @Column(name = "reminders_opt_out", nullable = false)
    private boolean remindersOptOut = false;

    @Column(name = "platform_role")
    private String platformRole;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected User() {
    }

    public User(String fullName, String email, String mobile, String locale) {
        this.fullName = fullName;
        this.email = email;
        this.mobile = mobile;
        if (locale != null) {
            this.locale = locale;
        }
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public boolean isSuperAdmin() {
        return "SUPER_ADMIN".equals(platformRole) && status == Status.ACTIVE;
    }

    public void activateWithPassword(String hash) {
        this.passwordHash = hash;
        if (status == Status.INVITED) {
            status = Status.ACTIVE;
        }
    }

    public void activate() {
        if (status == Status.INVITED) {
            status = Status.ACTIVE;
        }
    }

    public void grantSuperAdmin() {
        this.platformRole = "SUPER_ADMIN";
    }

    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getMobile() { return mobile; }
    public String getPasswordHash() { return passwordHash; }
    public Status getStatus() { return status; }
    public String getLocale() { return locale; }
    public String getPlatformRole() { return platformRole; }
    public Long getVersion() { return version; }

    public void setLocale(String locale) { this.locale = locale; }
    public boolean isRemindersOptOut() { return remindersOptOut; }
    public void setRemindersOptOut(boolean v) { this.remindersOptOut = v; }
    public void setEmail(String email) { this.email = email; }
    public void setMobile(String mobile) { this.mobile = mobile; }
}
