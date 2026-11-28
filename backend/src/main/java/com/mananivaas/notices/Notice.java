package com.mananivaas.notices;

import com.mananivaas.common.persistence.TenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * A society notice in English with an optional Telugu version (spec §2/§9). Residents see it once
 * published and its publish time has passed; without a Telugu version the English text is shown and
 * marked as such.
 */
@Entity
@Table(name = "notices")
public class Notice extends TenantEntity {

    public enum Status { DRAFT, PUBLISHED, ARCHIVED }

    @Column(name = "title_en", nullable = false)
    private String titleEn;

    @Column(name = "body_en", nullable = false)
    private String bodyEn;

    @Column(name = "title_te")
    private String titleTe;

    @Column(name = "body_te")
    private String bodyTe;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.DRAFT;

    @Column(name = "publish_at")
    private Instant publishAt;

    @Column(name = "published_by")
    private UUID publishedBy;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "email_residents", nullable = false)
    private boolean emailResidents;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Notice() {
    }

    public Notice(UUID apartmentId, String titleEn, String bodyEn, String titleTe, String bodyTe, UUID createdBy) {
        super(apartmentId, createdBy);
        edit(titleEn, bodyEn, titleTe, bodyTe);
    }

    public void edit(String titleEn, String bodyEn, String titleTe, String bodyTe) {
        this.titleEn = titleEn;
        this.bodyEn = bodyEn;
        this.titleTe = titleTe;
        this.bodyTe = bodyTe;
    }

    public void publish(UUID by, Instant at, boolean email) {
        this.status = Status.PUBLISHED;
        this.publishedBy = by;
        this.publishAt = at;
        this.emailResidents = email;
    }

    public void archive(Instant at) {
        this.status = Status.ARCHIVED;
        this.archivedAt = at;
    }

    public String getTitleEn() { return titleEn; }
    public String getBodyEn() { return bodyEn; }
    public String getTitleTe() { return titleTe; }
    public String getBodyTe() { return bodyTe; }
    public Status getStatus() { return status; }
    public Instant getPublishAt() { return publishAt; }
    public UUID getPublishedBy() { return publishedBy; }
    public Instant getArchivedAt() { return archivedAt; }
    public boolean isEmailResidents() { return emailResidents; }
    public Long getVersion() { return version; }
}
