package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProvider.ProviderSettlement;
import com.mananivaas.payments.provider.PaymentProvider.SettlementLine;
import com.mananivaas.payments.provider.PaymentProviders;
import com.mananivaas.payments.webhook.EventOutcome;
import com.mananivaas.payments.webhook.EventOutcome.RetryLater;

/**
 * Records provider settlements (spec §2 reconciliation, §5 cashbook). The provider's settlement is
 * fetched server-side and must reconcile exactly: {@code net = gross - fees - refunds}, line sums equal
 * the totals, every line is a known capture/refund of this society not settled before. Only then are
 * the fee (expense) and the clearing-to-bank movement written. Otherwise it is kept as DISCREPANCY,
 * no money moves, and the dashboard flags it.
 */
@Service
public class SettlementService {

    public record ItemView(SettlementItem.Kind kind, UUID paymentId, UUID reversalId, BigDecimal amount) {
    }

    public record SettlementView(UUID id, String provider, String externalSettlementId, BigDecimal gross, BigDecimal fees,
                                 BigDecimal refunds, BigDecimal net, LocalDate settledOn, UUID accountId, Settlement.Status status,
                                 List<String> issues, List<ItemView> items) {
    }

    private final SettlementRepository settlements;
    private final SettlementItemRepository items;
    private final PaymentRepository payments;
    private final PaymentReversalRepository reversals;
    private final GatewayAccountRepository gateways;
    private final PaymentProviders providers;
    private final CashbookService cashbook;
    private final TenantAccess access;
    private final AuditService audit;
    private final com.mananivaas.common.PeriodLocks periodLocks;

    public SettlementService(SettlementRepository settlements, SettlementItemRepository items, PaymentRepository payments,
                             PaymentReversalRepository reversals, GatewayAccountRepository gateways, PaymentProviders providers,
                             CashbookService cashbook, TenantAccess access, AuditService audit, com.mananivaas.common.PeriodLocks periodLocks) {
        this.periodLocks = periodLocks;
        this.settlements = settlements;
        this.items = items;
        this.payments = payments;
        this.reversals = reversals;
        this.gateways = gateways;
        this.providers = providers;
        this.cashbook = cashbook;
        this.access = access;
        this.audit = audit;
    }

    /** From a verified {@code settlement.processed} event. */
    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome onSettlementEvent(GatewayAccount ga, PaymentProvider provider, PaymentProvider.ProviderEvent ev) {
        String ext = ev.data().get("settlementId");
        if (ext == null || ext.isBlank() || ext.length() > 100) {
            throw new EventOutcome.NeedsReview("PAYLOAD_INCOMPLETE");
        }
        Settlement s = settlements.lockByExternal(ga.getApartmentId(), ga.getProvider(), ext).orElse(null);
        if (s != null && s.getStatus() == Settlement.Status.RECORDED) {
            return EventOutcome.ignored("DUPLICATE_SETTLEMENT");
        }
        ProviderSettlement ps = provider.fetchSettlement(ga.getMerchantRef(), ext);
        if (ps == null) {
            throw new RetryLater("SETTLEMENT_NOT_AVAILABLE");
        }
        if (s == null) {
            s = settlements.save(new Settlement(ga.getApartmentId(), ga.getId(), ga.getProvider(), ext, money(ps.grossPaise()),
                    money(ps.feesPaise()), money(ps.refundsPaise()), money(ps.netPaise()), ps.settledOn(), ga.getSettlementAccountId()));
            settlements.saveAndFlush(s);
        }
        return EventOutcome.processed(evaluate(ga, s, ps).name());
    }

    /** Re-fetches and re-validates a settlement kept as DISCREPANCY (e.g. after a late refund event). */
    @Transactional
    public SettlementView recheck(UUID apartmentId, UUID settlementId) {
        access.require(apartmentId, Permission.RECONCILE);
        Settlement s = settlements.lockOne(apartmentId, settlementId).orElseThrow(() -> ApiException.notFound("SETTLEMENT_NOT_FOUND"));
        if (s.getStatus() == Settlement.Status.DISCREPANCY) {
            GatewayAccount ga = gateways.findByApartmentIdAndId(apartmentId, s.getGatewayAccountId()).orElseThrow();
            PaymentProvider provider = providers.require(ga.getProvider());
            ProviderSettlement ps = provider.fetchSettlement(ga.getMerchantRef(), s.getExternalSettlementId());
            if (ps == null) {
                throw ApiException.unprocessable("SETTLEMENT_NOT_AVAILABLE", "The provider has no such settlement");
            }
            evaluate(ga, s, ps);
        }
        return view(apartmentId, s);
    }

    private Settlement.Status evaluate(GatewayAccount ga, Settlement s, ProviderSettlement ps) {
        UUID apartmentId = ga.getApartmentId();
        List<String> issues = new ArrayList<>();
        BigDecimal gross = money(ps.grossPaise());
        BigDecimal fees = money(ps.feesPaise());
        BigDecimal refunds = money(ps.refundsPaise());
        BigDecimal net = money(ps.netPaise());
        if (gross.compareTo(s.getGross()) != 0 || fees.compareTo(s.getFees()) != 0 || refunds.compareTo(s.getRefunds()) != 0
                || net.compareTo(s.getNet()) != 0) {
            issues.add("TOTALS_CHANGED_AT_PROVIDER");
        }
        if (ps.grossPaise() < 0 || ps.feesPaise() < 0 || ps.refundsPaise() < 0) {
            issues.add("NEGATIVE_TOTALS");
        }
        if (ps.grossPaise() - ps.feesPaise() - ps.refundsPaise() != ps.netPaise()) {
            issues.add("NET_NOT_EQUAL_GROSS_LESS_FEES_AND_REFUNDS");
        }
        long linePayments = 0;
        long lineRefunds = 0;
        List<SettlementItem> planned = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SettlementLine line : ps.lines()) {
            if (!seen.add(line.kind() + ":" + line.externalId())) {
                issues.add("DUPLICATE_LINE:" + line.externalId());
                continue;
            }
            if (SettlementLine.PAYMENT.equals(line.kind())) {
                linePayments += line.amountPaise();
                Payment p = payments.findByApartmentIdAndProviderAndExternalPaymentId(apartmentId, ga.getProvider(), line.externalId())
                        .orElse(null);
                if (p == null) {
                    issues.add("UNKNOWN_PAYMENT:" + line.externalId());
                } else if (money(line.amountPaise()).compareTo(p.getAmount()) != 0) {
                    issues.add("PAYMENT_AMOUNT_MISMATCH:" + line.externalId());
                } else if (items.existsByApartmentIdAndPaymentId(apartmentId, p.getId())) {
                    issues.add("PAYMENT_ALREADY_SETTLED:" + line.externalId());
                } else {
                    planned.add(new SettlementItem(apartmentId, s.getId(), SettlementItem.Kind.PAYMENT, p.getId(), null, p.getAmount()));
                }
            } else if (SettlementLine.REFUND.equals(line.kind())) {
                lineRefunds += line.amountPaise();
                PaymentReversal r = reversals.findByApartmentIdAndTypeAndExternalRef(apartmentId, PaymentReversal.Type.REFUND, line.externalId())
                        .orElse(null);
                if (r == null || r.getStatus() != PaymentReversal.Status.PROCESSED) {
                    issues.add("UNKNOWN_OR_UNPROCESSED_REFUND:" + line.externalId());
                } else if (money(line.amountPaise()).compareTo(r.getAmount()) != 0) {
                    issues.add("REFUND_AMOUNT_MISMATCH:" + line.externalId());
                } else if (items.existsByApartmentIdAndReversalId(apartmentId, r.getId())) {
                    issues.add("REFUND_ALREADY_SETTLED:" + line.externalId());
                } else {
                    planned.add(new SettlementItem(apartmentId, s.getId(), SettlementItem.Kind.REFUND, null, r.getId(), r.getAmount()));
                }
            } else {
                issues.add("UNKNOWN_LINE_KIND");
            }
        }
        if (linePayments != ps.grossPaise()) {
            issues.add("GROSS_NOT_EQUAL_SUM_OF_CAPTURES");
        }
        if (lineRefunds != ps.refundsPaise()) {
            issues.add("REFUNDS_NOT_EQUAL_SUM_OF_REFUND_LINES");
        }
        if (issues.size() > 50) {
            issues = new ArrayList<>(issues.subList(0, 50));
            issues.add("MORE_ISSUES_TRUNCATED");
        }
        if (issues.isEmpty()) {
            items.saveAll(planned);
            cashbook.recordSettlement(apartmentId, s.getId(), ga.getClearingAccountId(), s.getAccountId(), s.getFees(), s.getNet(),
                    periodLocks.openDate(apartmentId, s.getSettledOn()), s.getExternalSettlementId());
            s.setOutcome(Settlement.Status.RECORDED, List.of());
            audit.recordAs(null, apartmentId, "SETTLEMENT_RECORDED", "SETTLEMENT", s.getId(), Map.of(
                    "externalSettlementId", s.getExternalSettlementId(), "gross", s.getGross().toPlainString(),
                    "fees", s.getFees().toPlainString(), "refunds", s.getRefunds().toPlainString(), "net", s.getNet().toPlainString()));
        } else {
            s.setOutcome(Settlement.Status.DISCREPANCY, issues);
            audit.recordAs(null, apartmentId, "SETTLEMENT_DISCREPANCY", "SETTLEMENT", s.getId(), Map.of(
                    "externalSettlementId", s.getExternalSettlementId(), "issues", issues.size()));
        }
        settlements.saveAndFlush(s);
        return s.getStatus();
    }

    @Transactional(readOnly = true)
    public PageResponse<SettlementView> list(UUID apartmentId, Integer page, Integer size) {
        access.require(apartmentId, Permission.RECONCILE);
        var pageable = Paging.of(page, size, null, Map.of(), Sort.by(Sort.Order.desc("settledOn"), Sort.Order.desc("createdAt")));
        return PageResponse.of(settlements.findByApartmentId(apartmentId, pageable), s -> view(apartmentId, s));
    }

    @Transactional(readOnly = true)
    public SettlementView get(UUID apartmentId, UUID id) {
        access.require(apartmentId, Permission.RECONCILE);
        return view(apartmentId, settlements.findByApartmentIdAndId(apartmentId, id).orElseThrow(() -> ApiException.notFound("SETTLEMENT_NOT_FOUND")));
    }

    private SettlementView view(UUID apartmentId, Settlement s) {
        List<ItemView> list = items.findByApartmentIdAndSettlementId(apartmentId, s.getId()).stream()
                .map(i -> new ItemView(i.getKind(), i.getPaymentId(), i.getReversalId(), i.getAmount())).toList();
        return new SettlementView(s.getId(), s.getProvider(), s.getExternalSettlementId(), s.getGross(), s.getFees(), s.getRefunds(),
                s.getNet(), s.getSettledOn(), s.getAccountId(), s.getStatus(), s.getIssues(), list);
    }

    private static BigDecimal money(long paise) {
        return BigDecimal.valueOf(paise).movePointLeft(2).setScale(2);
    }
}
