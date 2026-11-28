package com.mananivaas.notices;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.notifications.NotificationJobs;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bilingual notices (spec §2 "Notices and reminders"). Staff draft, publish (now or at a future time)
 * and archive; residents see published ones only. Publishing can also email every active member once
 * (deduplicated per notice and person). Telugu is optional; residents reading in Telugu see the
 * English text marked as such when there is no Telugu version.
 */
@Service
public class NoticeService {

    public record NoticeRequest(@NotBlank @Size(max = 150) String titleEn, @NotBlank @Size(max = 4000) String bodyEn,
                                @Size(max = 150) String titleTe, @Size(max = 4000) String bodyTe, Long version) {
    }

    public record PublishRequest(Instant publishAt, boolean emailResidents) {
    }

    public record NoticeView(UUID id, String titleEn, String bodyEn, String titleTe, String bodyTe, boolean hasTelugu,
                             Notice.Status status, Instant publishAt, boolean emailResidents, Instant createdAt, Long version) {
    }

    private final NoticeRepository notices;
    private final NotificationJobs jobs;
    private final TenantAccess access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public NoticeService(NoticeRepository notices, NotificationJobs jobs, TenantAccess access, AuditService audit, JdbcTemplate jdbc,
                         Clock clock) {
        this.notices = notices;
        this.jobs = jobs;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<NoticeView> list(UUID apartmentId, boolean all) {
        TenantPrincipal p = access.require(apartmentId, Permission.NOTICE_READ);
        List<Notice> list = all && p.can(Permission.NOTICE_MANAGE)
                ? notices.all(apartmentId, PageRequest.of(0, 100))
                : notices.visible(apartmentId, clock.instant(), PageRequest.of(0, 50));
        return list.stream().map(NoticeService::view).toList();
    }

    @Transactional
    public NoticeView create(UUID apartmentId, NoticeRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.NOTICE_MANAGE);
        String[] te = telugu(req);
        Notice n = notices.save(new Notice(apartmentId, req.titleEn().trim(), req.bodyEn().trim(), te[0], te[1], actor.userId()));
        audit.record(apartmentId, "NOTICE_CREATED", "NOTICE", n.getId(), Map.of("telugu", te[0] != null));
        return view(n);
    }

    @Transactional
    public NoticeView update(UUID apartmentId, UUID id, NoticeRequest req) {
        access.require(apartmentId, Permission.NOTICE_MANAGE);
        Notice n = notices.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("NOTICE_NOT_FOUND"));
        if (req.version() == null || !Objects.equals(req.version(), n.getVersion())) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
        if (n.getStatus() != Notice.Status.DRAFT) {
            throw ApiException.unprocessable("NOTICE_NOT_EDITABLE", "Only drafts can be edited; archive and publish a new notice instead");
        }
        String[] te = telugu(req);
        n.edit(req.titleEn().trim(), req.bodyEn().trim(), te[0], te[1]);
        audit.record(apartmentId, "NOTICE_UPDATED", "NOTICE", n.getId(), Map.of("telugu", te[0] != null));
        return view(notices.saveAndFlush(n));
    }

    @Transactional
    public NoticeView publish(UUID apartmentId, UUID id, PublishRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.NOTICE_MANAGE);
        Notice n = notices.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("NOTICE_NOT_FOUND"));
        if (n.getStatus() != Notice.Status.DRAFT) {
            throw ApiException.unprocessable("NOTICE_NOT_EDITABLE", "Only drafts can be published");
        }
        Instant now = clock.instant();
        Instant at = req.publishAt() == null || req.publishAt().isBefore(now) ? now : req.publishAt();
        n.publish(actor.userId(), at, req.emailResidents());
        notices.saveAndFlush(n);
        int queued = 0;
        if (req.emailResidents()) {
            Map<String, String> payload = new HashMap<>();
            payload.put("noticeId", n.getId().toString());
            payload.put("titleEn", n.getTitleEn());
            payload.put("bodyEn", n.getBodyEn());
            if (n.getTitleTe() != null) {
                payload.put("titleTe", n.getTitleTe());
                payload.put("bodyTe", n.getBodyTe());
            }
            List<Map<String, Object>> members = jdbc.queryForList("""
                    SELECT DISTINCT u.id, u.locale FROM memberships m JOIN users u ON u.id = m.user_id
                    WHERE m.apartment_id = ? AND m.status = 'ACTIVE' AND u.status = 'ACTIVE' AND u.email IS NOT NULL
                    """, apartmentId);
            for (Map<String, Object> m : members) {
                UUID user = (UUID) m.get("id");
                if (jobs.enqueue(apartmentId, user, null, NotificationJobs.Template.NOTICE_PUBLISHED, (String) m.get("locale"),
                        "notice:" + n.getId() + ":" + user, payload, "PENDING", null, at, actor.userId())) {
                    queued++;
                }
            }
        }
        audit.record(apartmentId, "NOTICE_PUBLISHED", "NOTICE", n.getId(), Map.of("publishAt", at.toString(), "emailsQueued", queued));
        return view(n);
    }

    @Transactional
    public NoticeView archive(UUID apartmentId, UUID id) {
        access.require(apartmentId, Permission.NOTICE_MANAGE);
        Notice n = notices.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("NOTICE_NOT_FOUND"));
        if (n.getStatus() != Notice.Status.ARCHIVED) {
            n.archive(clock.instant());
            audit.record(apartmentId, "NOTICE_ARCHIVED", "NOTICE", n.getId(), Map.of());
            notices.saveAndFlush(n);
        }
        return view(n);
    }

    /** Telugu title and body come as a pair or not at all. */
    private static String[] telugu(NoticeRequest req) {
        String t = req.titleTe() == null || req.titleTe().isBlank() ? null : req.titleTe().trim();
        String b = req.bodyTe() == null || req.bodyTe().isBlank() ? null : req.bodyTe().trim();
        if ((t == null) != (b == null)) {
            throw ApiException.badRequest("TELUGU_INCOMPLETE", "Give both the Telugu title and text, or neither");
        }
        return new String[]{t, b};
    }

    static NoticeView view(Notice n) {
        return new NoticeView(n.getId(), n.getTitleEn(), n.getBodyEn(), n.getTitleTe(), n.getBodyTe(), n.getTitleTe() != null, n.getStatus(),
                n.getPublishAt(), n.isEmailResidents(), n.getCreatedAt(), n.getVersion());
    }

}
