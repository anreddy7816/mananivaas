package com.mananivaas.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.persistence.TenantLocks;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Effective-dated billing rules. A new rule starts on a month boundary and closes the previous open
 * rule. Rules cannot start in a month that already has maintenance invoices, so issued bills never
 * change silently (spec §2).
 */
@Service
public class BillingRuleService {

    public record RuleRequest(@NotNull BillingRule.Calculation calculation, BigDecimal amount, BigDecimal ratePerSqft,
                              @NotNull @Min(1) @Max(31) Integer dueDay, @NotNull LocalDate effectiveFrom) {
    }

    public record RuleResponse(UUID id, BillingRule.Calculation calculation, BigDecimal amount, BigDecimal ratePerSqft,
                               int dueDay, boolean lateFeeEnabled, LocalDate effectiveFrom, LocalDate effectiveTo, int ruleVersion) {
        static RuleResponse of(BillingRule r) {
            return new RuleResponse(r.getId(), r.getCalculation(), r.getAmount(), r.getRatePerSqft(), r.getDueDay(),
                    r.isLateFeeEnabled(), r.getEffectiveFrom(), r.getEffectiveTo(), r.getRuleVersion());
        }
    }

    private final BillingRuleRepository rules;
    private final InvoiceRepository invoices;
    private final TenantAccess access;
    private final AuditService audit;
    private final TenantLocks locks;
    private final Clock clock;

    public BillingRuleService(BillingRuleRepository rules, InvoiceRepository invoices, TenantAccess access, AuditService audit,
                              TenantLocks locks, Clock clock) {
        this.rules = rules;
        this.invoices = invoices;
        this.access = access;
        this.audit = audit;
        this.locks = locks;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RuleResponse> list(UUID apartmentId) {
        access.require(apartmentId, Permission.BILLING_READ);
        return rules.findByApartmentIdOrderByEffectiveFromDesc(apartmentId).stream().map(RuleResponse::of).toList();
    }

    @Transactional
    public RuleResponse create(UUID apartmentId, RuleRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.BILLING_RULES_WRITE);
        LocalDate from = BillingPeriods.requirePeriodStart(req.effectiveFrom());
        BigDecimal amount = null;
        BigDecimal rate = null;
        if (req.calculation() == BillingRule.Calculation.FIXED) {
            if (req.ratePerSqft() != null) {
                throw ApiException.badRequest("RULE_INVALID", "A fixed rule takes an amount, not a rate");
            }
            amount = Money.positive(req.amount(), "amount");
        } else {
            if (req.amount() != null || req.ratePerSqft() == null || req.ratePerSqft().signum() <= 0
                    || req.ratePerSqft().stripTrailingZeros().scale() > 4) {
                throw ApiException.badRequest("RULE_INVALID", "An area rule takes a positive rate per sq ft (max 4 decimals)");
            }
            rate = req.ratePerSqft().setScale(4, RoundingMode.UNNECESSARY);
        }
        // Serialize rule changes per society.
        locks.lock(apartmentId, "billing");

        List<BillingRule> existing = rules.findByApartmentIdOrderByEffectiveFromDesc(apartmentId);
        if (!existing.isEmpty() && !from.isAfter(existing.get(0).getEffectiveFrom())) {
            throw ApiException.unprocessable("RULE_NOT_AFTER_CURRENT",
                    "A new rule must start after the current rule's start month (" + existing.get(0).getEffectiveFrom() + ")");
        }
        if (invoices.existsByApartmentIdAndPeriodGreaterThanEqualAndType(apartmentId, from, Invoice.Type.MAINTENANCE)) {
            throw ApiException.unprocessable("RULE_PERIOD_ALREADY_BILLED",
                    "Invoices already exist from " + from + "; issued bills are not changed. Use adjustments instead.");
        }
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        if (from.isAfter(today.plusYears(1))) {
            throw ApiException.unprocessable("RULE_TOO_FAR_AHEAD", "A rule may start at most 12 months ahead");
        }
        if (!existing.isEmpty() && existing.get(0).getEffectiveTo() == null) {
            existing.get(0).closeAt(from.minusDays(1));
        }
        BillingRule rule = rules.save(new BillingRule(apartmentId, req.calculation(), amount, rate, req.dueDay(), from,
                rules.maxVersion(apartmentId) + 1, actor.userId()));
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("calculation", req.calculation().name());
        changes.put("amount", amount == null ? null : amount.toPlainString());
        changes.put("ratePerSqft", rate == null ? null : rate.toPlainString());
        changes.put("dueDay", req.dueDay());
        changes.put("effectiveFrom", from.toString());
        audit.record(apartmentId, "BILLING_RULE_CREATED", "BILLING_RULE", rule.getId(), changes);
        return RuleResponse.of(rule);
    }

    /** The rule covering a period, or 422 when none exists. */
    @Transactional(readOnly = true)
    public BillingRule ruleFor(UUID apartmentId, LocalDate period) {
        return rules.findByApartmentIdOrderByEffectiveFromDesc(apartmentId).stream().filter(r -> r.covers(period)).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("NO_BILLING_RULE", "No billing rule covers " + period));
    }
}
