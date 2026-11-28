package com.mananivaas.attachments;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

/**
 * Private evidence files (spec §8): PDF/JPEG/PNG only, detected from the file's magic bytes (the
 * client's content type and extension are ignored), at most 2 MB, SHA-256 stored. Downloads are
 * authorized per request; residents get only RESIDENTS-visibility files of approved expenses in a
 * published month (checked by the caller through {@link ResidentVisibility}).
 */
@Service
public class AttachmentService {
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    public record AttachmentView(UUID id, String fileName, String mime, int sizeBytes, String checksum,
                                 Attachment.Visibility visibility, Attachment.ScanStatus scanStatus, Instant createdAt,
                                 /** Whether the file can be downloaded now (passed the malware scan, or scanning is off). */
                                 boolean downloadable) {
    }

    public record Content(String fileName, String mime, byte[] bytes) {
    }

    /** Decides whether a resident may see an owner's RESIDENTS-visibility attachments. */
    public interface ResidentVisibility {
        boolean visibleToResidents(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId);
    }

    /** Checks that an owner object exists in the tenant (404 otherwise). */
    public interface OwnerCheck {
        void requireOwner(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId);
    }

    private final AttachmentRepository attachments;
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final AuditService audit;
    private final List<ResidentVisibility> residentVisibility;
    private final List<OwnerCheck> ownerChecks;
    private final com.mananivaas.attachments.scan.AttachmentScanJobs scans;
    private final com.mananivaas.attachments.scan.ScanProperties scanProps;

    public AttachmentService(AttachmentRepository attachments, JdbcTemplate jdbc, TenantAccess access, AuditService audit,
                             List<ResidentVisibility> residentVisibility, List<OwnerCheck> ownerChecks,
                             com.mananivaas.attachments.scan.AttachmentScanJobs scans,
                             com.mananivaas.attachments.scan.ScanProperties scanProps) {
        this.scans = scans;
        this.scanProps = scanProps;
        this.attachments = attachments;
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.residentVisibility = residentVisibility;
        this.ownerChecks = ownerChecks;
    }

    @Transactional
    public AttachmentView upload(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId, String fileName, byte[] bytes,
                                 Attachment.Visibility visibility) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_WRITE);
        ownerChecks.forEach(c -> c.requireOwner(apartmentId, ownerType, ownerId));
        if (bytes == null || bytes.length == 0) {
            throw ApiException.unprocessable("FILE_EMPTY", "The file is empty");
        }
        if (bytes.length > MAX_BYTES) {
            throw ApiException.unprocessable("FILE_TOO_LARGE", "Files may be at most 2 MB");
        }
        String mime = detectMime(bytes);
        if (mime == null) {
            throw ApiException.unprocessable("FILE_TYPE_NOT_ALLOWED", "Only PDF, JPEG and PNG files are accepted");
        }
        if (visibility == Attachment.Visibility.RESIDENTS && !actor.can(Permission.EXPENSE_APPROVE)) {
            throw ApiException.forbidden(); // sharing evidence with residents is an administrator decision
        }
        Attachment a = attachments.save(new Attachment(apartmentId, ownerType, ownerId, sanitize(fileName, mime), mime, bytes.length,
                Tokens.sha256(bytes), visibility == null ? Attachment.Visibility.PRIVATE : visibility, actor.userId()));
        attachments.saveAndFlush(a);
        jdbc.update("INSERT INTO attachment_contents (attachment_id, apartment_id, content) VALUES (?, ?, ?)", a.getId(), apartmentId, bytes);
        audit.record(apartmentId, "ATTACHMENT_ADDED", ownerType.name(), ownerId, Map.of(
                "attachment", a.getId().toString(), "mime", mime, "size", bytes.length, "visibility", a.getVisibility().name()));
        // Malware scan (ADR-0013) after commit, outside the transaction; the scan job retries if this attempt fails.
        UUID attachmentId = a.getId();
        com.mananivaas.common.util.AfterCommit.run(() -> scans.scanNow(apartmentId, attachmentId));
        return view(a);
    }

    /** Administrators decide what residents may see (e.g. only a redacted copy). */
    @Transactional
    public AttachmentView setVisibility(UUID apartmentId, UUID attachmentId, Attachment.Visibility visibility) {
        access.require(apartmentId, Permission.EXPENSE_APPROVE);
        Attachment a = attachments.findByApartmentIdAndId(apartmentId, attachmentId).orElseThrow(() -> ApiException.notFound("ATTACHMENT_NOT_FOUND"));
        if (a.getVisibility() != visibility) {
            a.setVisibility(visibility);
            audit.record(apartmentId, "ATTACHMENT_VISIBILITY_CHANGED", a.getOwnerType().name(), a.getOwnerId(), Map.of(
                    "attachment", a.getId().toString(), "visibility", visibility.name()));
            attachments.saveAndFlush(a);
        }
        return view(a);
    }

    @Transactional(readOnly = true)
    public Content download(UUID apartmentId, UUID attachmentId) {
        TenantPrincipal p = access.require(apartmentId, Permission.STATEMENT_READ);
        Attachment a = attachments.findByApartmentIdAndId(apartmentId, attachmentId).orElseThrow(() -> ApiException.notFound("ATTACHMENT_NOT_FOUND"));
        if (!p.can(Permission.EXPENSE_READ)) {
            boolean visible = a.getVisibility() == Attachment.Visibility.RESIDENTS
                    && residentVisibility.stream().anyMatch(v -> v.visibleToResidents(apartmentId, a.getOwnerType(), a.getOwnerId()));
            if (!visible) {
                throw ApiException.notFound("ATTACHMENT_NOT_FOUND");
            }
        }
        switch (a.getScanStatus()) {
            case INFECTED -> throw ApiException.unprocessable("FILE_QUARANTINED", "This file failed a malware scan and was removed");
            case SCAN_FAILED -> throw ApiException.conflict("FILE_SCAN_FAILED", "This file could not be scanned; ask an administrator to retry");
            case NOT_SCANNED -> {
                if (scanProps.enabled()) {
                    throw ApiException.conflict("FILE_SCAN_PENDING", "This file is still being checked; try again shortly");
                }
            }
            case CLEAN -> { }
        }
        byte[] bytes = jdbc.queryForObject("SELECT content FROM attachment_contents WHERE apartment_id = ? AND attachment_id = ?",
                byte[].class, apartmentId, attachmentId);
        return new Content(a.getFileName(), a.getMime(), bytes);
    }

    @Transactional(readOnly = true)
    public List<AttachmentView> forOwner(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId, boolean residentsOnly) {
        return attachments.findByApartmentIdAndOwnerTypeAndOwnerIdOrderByCreatedAt(apartmentId, ownerType, ownerId).stream()
                .filter(a -> !residentsOnly || residentCanSee(a))
                .map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public Map<UUID, List<AttachmentView>> forOwners(UUID apartmentId, Attachment.OwnerType ownerType, Collection<UUID> ownerIds,
                                                     boolean residentsOnly) {
        if (ownerIds.isEmpty()) {
            return Map.of();
        }
        return attachments.findByApartmentIdAndOwnerTypeAndOwnerIdIn(apartmentId, ownerType, ownerIds).stream()
                .filter(a -> !residentsOnly || residentCanSee(a))
                .collect(java.util.stream.Collectors.groupingBy(Attachment::getOwnerId,
                        java.util.stream.Collectors.mapping(this::view, java.util.stream.Collectors.toList())));
    }

    /** Residents see shared files only, and only once they passed the malware scan (when scanning is on). */
    private boolean residentCanSee(Attachment a) {
        return a.getVisibility() == Attachment.Visibility.RESIDENTS
                && downloadable(a.getScanStatus());
    }

    /** Staff retry of a file whose scan failed repeatedly (e.g. scanner was down). */
    @Transactional
    public AttachmentView rescan(UUID apartmentId, UUID attachmentId) {
        access.require(apartmentId, Permission.EXPENSE_WRITE);
        Attachment a = attachments.findByApartmentIdAndId(apartmentId, attachmentId).orElseThrow(() -> ApiException.notFound("ATTACHMENT_NOT_FOUND"));
        if (a.getScanStatus() != Attachment.ScanStatus.SCAN_FAILED) {
            throw ApiException.conflict("INVALID_SCAN_STATE", "Only files whose scan failed can be rescanned");
        }
        scans.requeue(apartmentId, attachmentId);
        audit.record(apartmentId, "ATTACHMENT_RESCAN_REQUESTED", a.getOwnerType().name(), a.getOwnerId(), Map.of("attachment", attachmentId.toString()));
        com.mananivaas.common.util.AfterCommit.run(() -> scans.scanNow(apartmentId, attachmentId));
        return new AttachmentView(a.getId(), a.getFileName(), a.getMime(), a.getSizeBytes(), a.getChecksum(), a.getVisibility(),
                Attachment.ScanStatus.NOT_SCANNED, a.getCreatedAt(), false);
    }

    /** Type from content, never from the client: PDF, PNG or JPEG; null otherwise. */
    static String detectMime(byte[] b) {
        if (startsWith(b, new byte[]{'%', 'P', 'D', 'F', '-'})) {
            return "application/pdf";
        }
        if (startsWith(b, new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A})) {
            return "image/png";
        }
        if (startsWith(b, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            return "image/jpeg";
        }
        return null;
    }

    private static boolean startsWith(byte[] b, byte[] prefix) {
        return b.length >= prefix.length && Arrays.equals(Arrays.copyOf(b, prefix.length), prefix);
    }

    static String sanitize(String fileName, String mime) {
        String base = fileName == null ? "file" : fileName.replaceAll(".*[/\\\\]", "").replaceAll("[^A-Za-z0-9._ -]", "_");
        base = base.replaceAll("\\.[A-Za-z0-9]{1,5}$", "");
        if (base.isBlank()) {
            base = "file";
        }
        if (base.length() > 100) {
            base = base.substring(0, 100);
        }
        String ext = switch (mime) {
            case "application/pdf" -> ".pdf";
            case "image/png" -> ".png";
            default -> ".jpg";
        };
        return base + ext;
    }

    private AttachmentView view(Attachment a) {
        return new AttachmentView(a.getId(), a.getFileName(), a.getMime(), a.getSizeBytes(), a.getChecksum(), a.getVisibility(),
                a.getScanStatus(), a.getCreatedAt(), downloadable(a.getScanStatus()));
    }

    private boolean downloadable(Attachment.ScanStatus status) {
        return status == Attachment.ScanStatus.CLEAN || (status == Attachment.ScanStatus.NOT_SCANNED && !scanProps.enabled());
    }
}
