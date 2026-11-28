package com.mananivaas.attachments;

import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Metadata of a private evidence file (content in {@code attachment_contents}). Type is checked by
 * magic bytes, size is capped, the SHA-256 checksum is stored. {@code scanStatus} is written only by the malware scan
 * job (ADR-0013): NOT_SCANNED until ClamAV reports CLEAN or INFECTED; SCAN_FAILED after repeated scanner errors.
 */
@Entity
@Table(name = "attachments")
public class Attachment extends TenantEntity {

    public enum OwnerType { EXPENSE }

    public enum Visibility { PRIVATE, RESIDENTS }

    public enum ScanStatus { NOT_SCANNED, CLEAN, INFECTED, SCAN_FAILED }

    @Enumerated(EnumType.STRING)
    @Column(name = "owner_type", nullable = false, updatable = false)
    private OwnerType ownerType;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "mime", nullable = false, updatable = false)
    private String mime;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private int sizeBytes;

    @Column(name = "checksum", nullable = false, updatable = false)
    private String checksum;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false)
    private Visibility visibility;

    @Enumerated(EnumType.STRING)
    @Column(name = "scan_status", nullable = false, updatable = false)
    private ScanStatus scanStatus = ScanStatus.NOT_SCANNED;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Attachment() {
    }

    public Attachment(UUID apartmentId, OwnerType ownerType, UUID ownerId, String fileName, String mime, int sizeBytes,
                      String checksum, Visibility visibility, UUID createdBy) {
        super(apartmentId, createdBy);
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.fileName = fileName;
        this.mime = mime;
        this.sizeBytes = sizeBytes;
        this.checksum = checksum;
        this.visibility = visibility;
    }

    public void setVisibility(Visibility visibility) { this.visibility = visibility; }

    public OwnerType getOwnerType() { return ownerType; }
    public UUID getOwnerId() { return ownerId; }
    public String getFileName() { return fileName; }
    public String getMime() { return mime; }
    public int getSizeBytes() { return sizeBytes; }
    public String getChecksum() { return checksum; }
    public Visibility getVisibility() { return visibility; }
    public ScanStatus getScanStatus() { return scanStatus; }
}
