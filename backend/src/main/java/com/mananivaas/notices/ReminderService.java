package com.mananivaas.notices;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.notifications.NotificationJobs;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Due/overdue reminders (spec §2): each goes only to the flat's own billing-responsible member — never
 * a list of defaulters, never to other residents (no public shaming). Opt-out is honoured (recorded as
 * SKIPPED). Deduplicated: a manual reminder at most once per flat per day; a scheduled one at most
 * once per invoice and offset. The schedule is per society: off by default, offsets in days from the
 * due date.
 */
@Service
public class ReminderService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    public record ReminderRequest(@Size(max = 500) List<UUID> flatIds) {
    }

    public record ReminderResult(int queued, int alreadySentToday, int optedOut, int noRecipient) {
    }

    private record Due(UUID flatId, String flat, BigDecimal outstanding, LocalDate oldest, UUID userId, String locale, boolean optOut) {
    }

    private final NotificationJobs jobs;
    private final TenantAccess access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ReminderService(NotificationJobs jobs, TenantAccess access, AuditService audit, JdbcTemplate jdbc,
                           PlatformTransactionManager txManager, Clock clock) {
        this.jobs = jobs;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    /** Staff action: remind the given flats (or every flat with an overdue amount when none are given). */
    @Transactional
    public ReminderResult send(UUID apartmentId, ReminderRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.REMINDER_SEND);
        LocalDate today = today();
        Set<UUID> wanted = req == null || req.flatIds() == null ? Set.of() : Set.copyOf(req.flatIds());
        int queued = 0;
        int already = 0;
        int optedOut = 0;
        int none = 0;
        for (Due d : dues(apartmentId, today)) {
            if (wanted.isEmpty() ? !d.oldest().isBefore(today) : !wanted.contains(d.flatId())) {
                continue; // bulk sends only to overdue flats; explicit selection may include not-yet-due
            }
            if (d.userId() == null) {
                none++;
                continue;
            }
            String status = d.optOut() ? "SKIPPED" : "PENDING";
            boolean added = jobs.enqueue(apartmentId, d.userId(), d.flatId(), NotificationJobs.Template.DUES_REMINDER, d.locale(),
                    "manual:" + d.flatId() + ":" + today, payload(d), status, d.optOut() ? "OPTED_OUT" : null, null, actor.userId());
            if (!added) {
                already++;
            } else if (d.optOut()) {
                optedOut++;
            } else {
                queued++;
            }
        }
        audit.record(apartmentId, "REMINDERS_QUEUED", "APARTMENT", apartmentId, Map.of("queued", queued, "alreadySentToday", already,
                "optedOut", optedOut, "noRecipient", none));
        return new ReminderResult(queued, already, optedOut, none);
    }

    /** Daily job: queue scheduled reminders for every society that enabled them. @return reminders queued */
    public int runSchedule() {
        LocalDate today = today();
        List<Map<String, Object>> societies = jdbc.queryForList(
                "SELECT id, reminder_offsets FROM apartments WHERE reminders_enabled AND status = 'ACTIVE'");
        int total = 0;
        for (Map<String, Object> s : societies) {
            UUID apartmentId = (UUID) s.get("id");
            Set<Long> offsets = Arrays.stream(((String) s.get("reminder_offsets")).split(",")).map(String::trim).map(Long::parseLong)
                    .collect(Collectors.toSet());
            Integer n = tx.execute(st -> scheduleFor(apartmentId, offsets, today));
            total += n == null ? 0 : n;
        }
        return total;
    }

    private int scheduleFor(UUID apartmentId, Set<Long> offsets, LocalDate today) {
        Map<UUID, Due> byFlat = dues(apartmentId, today).stream().collect(Collectors.toMap(Due::flatId, d -> d));
        List<Map<String, Object>> invoices = jdbc.queryForList("""
                SELECT id, flat_id, due_date FROM invoices
                WHERE apartment_id = ? AND total + adjustments_total - paid_total > 0
                """, apartmentId);
        int queued = 0;
        for (Map<String, Object> inv : invoices) {
            LocalDate due = ((java.sql.Date) inv.get("due_date")).toLocalDate();
            long offset = ChronoUnit.DAYS.between(due, today);
            Due d = byFlat.get((UUID) inv.get("flat_id"));
            if (!offsets.contains(offset) || d == null || d.userId() == null) {
                continue;
            }
            if (jobs.enqueue(apartmentId, d.userId(), d.flatId(), NotificationJobs.Template.DUES_REMINDER, d.locale(),
                    "auto:" + inv.get("id") + ":" + offset, payload(d), d.optOut() ? "SKIPPED" : "PENDING",
                    d.optOut() ? "OPTED_OUT" : null, null, null) && !d.optOut()) {
                queued++;
            }
        }
        return queued;
    }

    /** Outstanding per flat with its current billing-responsible member (if any). */
    private List<Due> dues(UUID apartmentId, LocalDate today) {
        return new ArrayList<>(jdbc.query("""
                SELECT f.id AS flat_id,
                       CASE WHEN b.code IS NULL THEN f.flat_code ELSE b.code || '-' || f.flat_code END AS flat,
                       SUM(i.total + i.adjustments_total - i.paid_total) AS outstanding, MIN(i.due_date) AS oldest,
                       r.user_id, r.locale, r.reminders_opt_out
                FROM invoices i
                JOIN flats f ON f.apartment_id = i.apartment_id AND f.id = i.flat_id
                LEFT JOIN blocks b ON b.apartment_id = f.apartment_id AND b.id = f.block_id
                LEFT JOIN LATERAL (
                    SELECT u.id AS user_id, u.locale, u.reminders_opt_out
                    FROM flat_members fm
                    JOIN memberships m ON m.apartment_id = fm.apartment_id AND m.id = fm.membership_id AND m.status = 'ACTIVE'
                    JOIN users u ON u.id = m.user_id AND u.status = 'ACTIVE'
                    WHERE fm.apartment_id = f.apartment_id AND fm.flat_id = f.id AND fm.billing_responsible
                      AND fm.start_date <= ? AND (fm.end_date IS NULL OR fm.end_date >= ?)
                    LIMIT 1) r ON true
                WHERE i.apartment_id = ? AND i.total + i.adjustments_total - i.paid_total > 0
                GROUP BY f.id, b.code, f.flat_code, r.user_id, r.locale, r.reminders_opt_out
                """, (rs, i) -> new Due(rs.getObject("flat_id", UUID.class), rs.getString("flat"), rs.getBigDecimal("outstanding"),
                rs.getDate("oldest").toLocalDate(), rs.getObject("user_id", UUID.class), rs.getString("locale"),
                rs.getBoolean("reminders_opt_out")), today, today, apartmentId));
    }

    private static Map<String, String> payload(Due d) {
        return Map.of("flatId", d.flatId().toString(), "flat", d.flat(), "amount", ReceiptPdfRenderer.inr(d.outstanding()),
                "dueDate", DAY.format(d.oldest()));
    }
}
