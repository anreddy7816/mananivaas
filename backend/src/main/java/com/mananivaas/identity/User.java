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

    @Column(name = "mfa_enabled", nullable = false)
    private boolean mfaEnabled = false;

    /** TOTP secret, AES-GCM encrypted ({@link SecretBox}); never exposed. */
    @Column(name = "mfa_secret_enc")
    private String mfaSecretEnc;

    /** Secret awaiting confirmation during enrolment. */
    @Column(name = "mfa_pending_enc")
    private String mfaPendingEnc;

    @Column(name = "mfa_enabled_at")
    private Instant mfaEnabledAt;

    /** Last accepted TOTP time step: a code is never accepted twice. */
    @Column(name = "mfa_last_step")
    private Long mfaLastStep;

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

    public void startMfaEnrolment(String pendingEnc) {
        this.mfaPendingEnc = pendingEnc;
    }

    public void confirmMfa(Instant at, long step) {
        this.mfaSecretEnc = mfaPendingEnc;
        this.mfaPendingEnc = null;
        this.mfaEnabled = true;
        this.mfaEnabledAt = at;
        this.mfaLastStep = step;
    }

    public void disableMfa() {
        this.mfaEnabled = false;
        this.mfaSecretEnc = null;
        this.mfaPendingEnc = null;
        this.mfaEnabledAt = null;
        this.mfaLastStep = null;
    }

    /** Records a used TOTP step; false if it (or a later one) was already used (replay). */
    public boolean useMfaStep(long step) {
        if (mfaLastStep != null && step <= mfaLastStep) {
            return false;
        }
        this.mfaLastStep = step;
        return true;
    }

    public boolean isMfaEnabled() { return mfaEnabled; }
    public String getMfaSecretEnc() { return mfaSecretEnc; }
    public String getMfaPendingEnc() { return mfaPendingEnc; }
    public Instant getMfaEnabledAt() { return mfaEnabledAt; }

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
