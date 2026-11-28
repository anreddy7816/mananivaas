package com.mananivaas.statements;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.attachments.Attachment;
import com.mananivaas.attachments.AttachmentService;
import com.mananivaas.audit.AuditService;
import com.mananivaas.billing.BillingPeriods;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.statements.StatementCalculator.Snapshot;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Month-end workflow (spec §2): preview (writes nothing) → lock a new version (treasurer/admin; warnings
 * must be acknowledged) → publish to residents (admin) → reopen with a reason (admin), which keeps the
 * old version and allows a new one. While a month is locked or published no cash movement can be dated
 * in it ({@code PeriodLocks}). Residents only ever see published versions.
 */
@Service
public class StatementService {

    public record PeriodRequest(@NotNull LocalDate period) {
    }

    public record LockRequest(@NotNull LocalDate period, boolean acknowledgeWarnings) {
    }

    public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record StatementSummary(UUID id, LocalDate period, int version, MonthlyStatement.Status status, BigDecimal closingTotal,
                                   Instant lockedAt, Instant publishedAt, Instant reopenedAt, String reopenReason) {
    }

    public record StatementView(StatementSummary statement, Snapshot snapshot) {
    }

    private final MonthlyStatementRepository statements;
    private final StatementCalculator calculator;
    private final AttachmentService attachments;
    private final TenantAccess access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public StatementService(MonthlyStatementRepository statements, StatementCalculator calculator, AttachmentService attachments,
                            TenantAccess access, AuditService audit, JdbcTemplate jdbc, ObjectMapper json, Clock clock) {
        this.statements = statements;
        this.calculator = calculator;
        this.attachments = attachments;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Snapshot preview(UUID apartmentId, PeriodRequest req) {
        access.require(apartmentId, Permission.STATEMENT_PREPARE);
        return calculator.compute(apartmentId, req.period());
    }

    @Transactional
    public StatementView lock(UUID apartmentId, LockRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.STATEMENT_PREPARE);
        LocalDate period = BillingPeriods.requirePeriodStart(req.period());
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        if (!BillingPeriods.periodEnd(period).isBefore(today)) {
            throw ApiException.unprocessable("PERIOD_NOT_ENDED", "Only completed months can be locked");
        }
        // Serialize with cash movements of this society while the snapshot is taken.
        jdbc.queryForList("SELECT id FROM financial_accounts WHERE apartment_id = ? FOR UPDATE", apartmentId);
        if (statements.current(apartmentId, period, EnumSet.of(MonthlyStatement.Status.LOCKED, MonthlyStatement.Status.PUBLISHED)).isPresent()) {
            throw ApiException.conflict("STATEMENT_ALREADY_LOCKED", "This month is already locked; reopen it to prepare a new version");
        }
        Snapshot snap = calculator.compute(apartmentId, period);
        if (!snap.warnings().isEmpty() && !req.acknowledgeWarnings()) {
            List<ApiException.FieldError> errs = new ArrayList<>();
            snap.warnings().forEach(w -> errs.add(new ApiException.FieldError("warnings", w, w)));
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "STATEMENT_HAS_WARNINGS",
                    "Review the warnings and confirm to lock anyway", errs);
        }
        int version = statements.findByApartmentIdAndPeriodOrderByStatementVersionDesc(apartmentId, period).stream()
                .mapToInt(MonthlyStatement::getStatementVersion).max().orElse(0) + 1;
        MonthlyStatement s;
        try {
            s = statements.saveAndFlush(new MonthlyStatement(apartmentId, period, version, write(snap), snap.totals().closing(),
                    actor.userId(), clock.instant()));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("STATEMENT_ALREADY_LOCKED", "This month was locked by someone else");
        }
        audit.record(apartmentId, "STATEMENT_LOCKED", "MONTHLY_STATEMENT", s.getId(), Map.of("period", period.toString(),
                "version", version, "closing", snap.totals().closing().toPlainString(), "warnings", snap.warnings().size()));
        return new StatementView(summary(s), snap);
    }

    @Transactional
    public StatementView publish(UUID apartmentId, UUID id) {
        TenantPrincipal actor = access.require(apartmentId, Permission.STATEMENT_PUBLISH);
        MonthlyStatement s = statements.lockOne(apartmentId, id).orElseThrow(() -> ApiException.notFound("STATEMENT_NOT_FOUND"));
        if (s.getStatus() != MonthlyStatement.Status.LOCKED) {
            throw ApiException.unprocessable("INVALID_STATEMENT_STATE", "Only a locked statement can be published");
        }
        s.publish(actor.userId(), clock.instant());
        audit.record(apartmentId, "STATEMENT_PUBLISHED", "MONTHLY_STATEMENT", s.getId(), Map.of("period", s.getPeriod().toString(),
                "version", s.getStatementVersion()));
        statements.saveAndFlush(s);
        return new StatementView(summary(s), read(s));
    }

    @Transactional
    public StatementView reopen(UUID apartmentId, UUID id, ReasonRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.STATEMENT_PUBLISH);
        MonthlyStatement s = statements.lockOne(apartmentId, id).orElseThrow(() -> ApiException.notFound("STATEMENT_NOT_FOUND"));
        if (s.getStatus() == MonthlyStatement.Status.REOPENED) {
            throw ApiException.unprocessable("INVALID_STATEMENT_STATE", "This version is already reopened");
        }
        MonthlyStatement.Status from = s.getStatus();
        s.reopen(actor.userId(), clock.instant(), req.reason().trim());
        audit.record(apartmentId, "STATEMENT_REOPENED", "MONTHLY_STATEMENT", s.getId(), Map.of("period", s.getPeriod().toString(),
                "version", s.getStatementVersion(), "from", from.name(), "reason", req.reason().trim()));
        statements.saveAndFlush(s);
        return new StatementView(summary(s), read(s));
    }

    @Transactional(readOnly = true)
    public List<StatementSummary> list(UUID apartmentId) {
        TenantPrincipal p = access.require(apartmentId, Permission.STATEMENT_READ);
        List<MonthlyStatement> list = p.can(Permission.STATEMENT_PREPARE)
                ? statements.findByApartmentIdOrderByPeriodDescStatementVersionDesc(apartmentId)
                : statements.findByApartmentIdAndStatusOrderByPeriodDesc(apartmentId, MonthlyStatement.Status.PUBLISHED);
        return list.stream().map(StatementService::summary).toList();
    }

    @Transactional(readOnly = true)
    public StatementView get(UUID apartmentId, UUID id) {
        MonthlyStatement s = visible(apartmentId, id);
        return new StatementView(summary(s), read(s));
    }

    /** Evidence files of the statement's expenses: residents get RESIDENTS-visibility files only. */
    @Transactional(readOnly = true)
    public Map<UUID, List<AttachmentService.AttachmentView>> attachments(UUID apartmentId, UUID id) {
        TenantPrincipal p = access.require(apartmentId, Permission.STATEMENT_READ);
        MonthlyStatement s = visible(apartmentId, id);
        List<UUID> expenseIds = read(s).expenses().stream().map(e -> UUID.fromString(e.id())).toList();
        return attachments.forOwners(apartmentId, Attachment.OwnerType.EXPENSE, expenseIds, !p.can(Permission.EXPENSE_READ));
    }

    @Transactional(readOnly = true)
    public StatementDocuments.Document document(UUID apartmentId, UUID id, String format, String locale) {
        MonthlyStatement s = visible(apartmentId, id);
        Snapshot snap = read(s);
        return "csv".equalsIgnoreCase(format) ? StatementDocuments.csv(s, snap, clock.instant())
                : StatementDocuments.pdf(s, snap, "te-IN".equals(locale) ? "te-IN" : "en-IN", clock.instant());
    }

    // ------------------------------------------------------------------ helpers

    private MonthlyStatement visible(UUID apartmentId, UUID id) {
        TenantPrincipal p = access.require(apartmentId, Permission.STATEMENT_READ);
        MonthlyStatement s = statements.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("STATEMENT_NOT_FOUND"));
        if (!p.can(Permission.STATEMENT_PREPARE) && s.getStatus() != MonthlyStatement.Status.PUBLISHED) {
            throw ApiException.notFound("STATEMENT_NOT_FOUND");
        }
        return s;
    }

    private String write(Snapshot s) {
        try {
            return json.writeValueAsString(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Snapshot read(MonthlyStatement s) {
        try {
            return json.readValue(s.getSnapshotJson(), Snapshot.class);
        } catch (Exception e) {
            throw new IllegalStateException("Unreadable statement snapshot " + s.getId(), e);
        }
    }

    static StatementSummary summary(MonthlyStatement s) {
        return new StatementSummary(s.getId(), s.getPeriod(), s.getStatementVersion(), s.getStatus(), s.getClosingTotal(), s.getLockedAt(),
                s.getPublishedAt(), s.getReopenedAt(), s.getReopenReason());
    }
}
