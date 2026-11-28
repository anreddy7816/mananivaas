package com.mananivaas.membership;

import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "invitations")
public class Invitation extends TenantEntity {

    public enum Channel { EMAIL, MOBILE }

    public enum DeliveryStatus { PENDING, SENT, FAILED, NO_PROVIDER }

    @Column(name = "membership_id", nullable = false, updatable = false)
    private UUID membershipId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "token_hash", nullable = false, updatable = false)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, updatable = false)
    private Channel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_status", nullable = false)
    private DeliveryStatus deliveryStatus = DeliveryStatus.PENDING;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    protected Invitation() {
    }

    public Invitation(UUID apartmentId, UUID membershipId, UUID userId, String tokenHash, Channel channel,
                      Instant expiresAt, UUID createdBy) {
        super(apartmentId, createdBy);
        this.membershipId = membershipId;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.channel = channel;
        this.expiresAt = expiresAt;
    }

    public boolean isUsable(Instant now) {
        return consumedAt == null && expiresAt.isAfter(now);
    }

    public void consume(Instant now) {
        this.consumedAt = now;
    }

    public void expire(Instant now) {
        if (consumedAt == null && expiresAt.isAfter(now)) {
            this.expiresAt = now;
        }
    }

    public UUID getMembershipId() { return membershipId; }
    public UUID getUserId() { return userId; }
    public Channel getChannel() { return channel; }
    public DeliveryStatus getDeliveryStatus() { return deliveryStatus; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getConsumedAt() { return consumedAt; }

    public void setDeliveryStatus(DeliveryStatus deliveryStatus) { this.deliveryStatus = deliveryStatus; }
}
