package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.cashbook.CashbookEntry;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProvider.ProviderEvent;
import com.mananivaas.payments.webhook.EventOutcome;
import com.mananivaas.payments.webhook.EventOutcome.NeedsReview;
import com.mananivaas.payments.webhook.EventOutcome.RetryLater;
import com.mananivaas.receipts.ReceiptService;

/**
 * Applies verified provider events to the books. Every handler is idempotent and runs inside the
 * event-processing transaction; the payment, allocations, cashbook receipt, receipt and audit row of a
 * capture commit together (spec §7). Checks before any money effect: the merchant maps to the order's
 * society, the order exists, amount and currency equal the order, and the provider's own record
 * (server-side fetch) agrees with the event.
 */
@Service
public class OnlinePaymentService {

    private final PaymentOrderRepository orders;
    private final PaymentRepository payments;
    private final PaymentReversalRepository reversals;
    private final PaymentEffects effects;
    private final CashbookService cashbook;
    private final ReceiptService receipts;
    private final DocumentNumbers numbers;
    private final AuditService audit;
    private final com.mananivaas.common.PeriodLocks periodLocks;
    private final Clock clock;

    public OnlinePaymentService(PaymentOrderRepository orders, PaymentRepository payments, PaymentReversalRepository reversals,
                                PaymentEffects effects, CashbookService cashbook, ReceiptService receipts, DocumentNumbers numbers,
                                AuditService audit, com.mananivaas.common.PeriodLocks periodLocks, Clock clock) {
        this.periodLocks = periodLocks;
        this.orders = orders;
        this.payments = payments;
        this.reversals = reversals;
        this.effects = effects;
        this.cashbook = cashbook;
        this.receipts = receipts;
        this.numbers = numbers;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ capture / failure

    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome captured(GatewayAccount ga, PaymentProvider provider, ProviderEvent ev) {
        UUID apartmentId = ga.getApartmentId();
        String orderExt = required(ev, "orderId");
        String paymentExt = required(ev, "paymentId");
        long paise = paise(ev);
        PaymentOrder order = orders.lockByExternal(apartmentId, ga.getProvider(), orderExt)
                .orElseThrow(() -> new NeedsReview("ORDER_NOT_FOUND"));
        if (!order.getGatewayAccountId().equals(ga.getId())) {
            throw new NeedsReview("MERCHANT_MISMATCH");
        }
        if (payments.findByApartmentIdAndProviderAndExternalPaymentId(apartmentId, ga.getProvider(), paymentExt).isPresent()) {
            return EventOutcome.ignored("DUPLICATE_CAPTURE");
        }
        if (!"INR".equals(ev.data().get("currency")) || paise != Money.toPaise(order.getAmount())) {
            throw new NeedsReview("AMOUNT_MISMATCH");
        }
        PaymentProvider.ProviderPayment fetched = provider.fetchPayment(ga.getMerchantRef(), paymentExt);
        if (fetched == null || fetched.state() != PaymentProvider.PaymentState.CAPTURED || !orderExt.equals(fetched.externalOrderId())
                || fetched.amountPaise() != paise || !"INR".equals(fetched.currency())) {
            throw new NeedsReview("PROVIDER_STATE_MISMATCH");
        }
        Payment p = capture(ga, order, paymentExt, ev.occurredAt());
        return EventOutcome.processed(p.getNumber());
    }

    /**
     * Records the captured money. If the order was already paid (double capture of one order) the
     * whole amount becomes advance credit for the flat rather than being lost or double-applied.
     */
    private Payment capture(GatewayAccount ga, PaymentOrder order, String paymentExt, Instant capturedAt) {
        UUID apartmentId = ga.getApartmentId();
        boolean secondCapture = order.getStatus() == PaymentOrder.Status.PAID;
        AllocationPlanner.Plan plan = effects.planLocked(apartmentId, order.getFlatId(),
                secondCapture ? List.of() : order.getInvoiceIds(), order.getAmount());
        LocalDate paidOn = capturedAt.atZone(ClockConfig.SOCIETY_ZONE).toLocalDate();
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        if (paidOn.isAfter(today)) {
            paidOn = today;
        }
        paidOn = periodLocks.openDate(apartmentId, paidOn); // money already captured: book it in an open month
        Payment p = payments.save(Payment.online(apartmentId, order.getFlatId(), numbers.next(apartmentId, DocumentNumbers.Kind.PAYMENT),
                order.getAmount(), order.getId(), ga.getProvider(), paymentExt, paidOn, ga.getClearingAccountId(), plan.advance(),
                order.getCreatedBy(), clock.instant()));
        payments.saveAndFlush(p);
        effects.applyPlan(apartmentId, p.getId(), plan, null);
        if (!secondCapture) {
            order.markPaid(clock.instant());
            orders.saveAndFlush(order);
        }
        cashbook.recordReceipt(apartmentId, ga.getClearingAccountId(), p.getId(), p.getAmount(), paidOn, "Online payment " + p.getNumber(), null);
        receipts.issue(apartmentId, p, null);
        audit.recordAs(null, apartmentId, "ONLINE_PAYMENT_CAPTURED", "PAYMENT", p.getId(), Map.of(
                "number", p.getNumber(), "order", order.getNumber(), "amount", p.getAmount().toPlainString(),
                "allocated", plan.allocated().toPlainString(), "advance", plan.advance().toPlainString(),
                "provider", ga.getProvider(), "externalPaymentId", paymentExt, "secondCapture", secondCapture));
        return p;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome failed(GatewayAccount ga, ProviderEvent ev) {
        String orderExt = required(ev, "orderId");
        PaymentOrder order = orders.lockByExternal(ga.getApartmentId(), ga.getProvider(), orderExt)
                .orElseThrow(() -> new NeedsReview("ORDER_NOT_FOUND"));
        if (!order.getGatewayAccountId().equals(ga.getId())) {
            throw new NeedsReview("MERCHANT_MISMATCH");
        }
        if (order.getStatus() != PaymentOrder.Status.CREATED) {
            return EventOutcome.ignored("ORDER_" + order.getStatus()); // a late failure never undoes a capture
        }
        String reason = ev.data().getOrDefault("reason", "FAILED");
        order.markFailed(reason.length() > 100 ? reason.substring(0, 100) : reason);
        orders.saveAndFlush(order);
        audit.recordAs(null, ga.getApartmentId(), "ONLINE_PAYMENT_FAILED", "PAYMENT_ORDER", order.getId(), Map.of(
                "order", order.getNumber(), "reason", order.getFailureReason()));
        return EventOutcome.processed("ORDER_FAILED");
    }

    /** Called by the reconciliation job when the provider reports an unpaid order as expired. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void expire(UUID apartmentId, UUID orderId) {
        orders.lockOne(apartmentId, orderId).ifPresent(o -> {
            if (o.getStatus() == PaymentOrder.Status.CREATED || o.getStatus() == PaymentOrder.Status.FAILED) {
                o.markExpired();
                orders.saveAndFlush(o);
            }
        });
    }

    // ------------------------------------------------------------------ refunds / chargebacks

    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome refundProcessed(GatewayAccount ga, ProviderEvent ev) {
        UUID apartmentId = ga.getApartmentId();
        String refundExt = required(ev, "refundId");
        PaymentReversal r = reversals.lockByExternal(apartmentId, PaymentReversal.Type.REFUND, refundExt)
                .orElseThrow(() -> new RetryLater("REFUND_NOT_YET_KNOWN"));
        if (r.getStatus() == PaymentReversal.Status.PROCESSED) {
            return EventOutcome.ignored("DUPLICATE_REFUND");
        }
        if (r.getStatus() == PaymentReversal.Status.FAILED) {
            throw new NeedsReview("REFUND_ALREADY_FAILED");
        }
        if (paise(ev) != Money.toPaise(r.getAmount())) {
            throw new NeedsReview("AMOUNT_MISMATCH");
        }
        Payment p = payments.lockOne(apartmentId, r.getPaymentId()).orElseThrow();
        applyReversal(apartmentId, p, r, null);
        return EventOutcome.processed("REFUND_PROCESSED");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome refundFailed(GatewayAccount ga, ProviderEvent ev) {
        UUID apartmentId = ga.getApartmentId();
        String refundExt = required(ev, "refundId");
        PaymentReversal r = reversals.lockByExternal(apartmentId, PaymentReversal.Type.REFUND, refundExt)
                .orElseThrow(() -> new RetryLater("REFUND_NOT_YET_KNOWN"));
        if (r.getStatus() != PaymentReversal.Status.PENDING) {
            return r.getStatus() == PaymentReversal.Status.FAILED ? EventOutcome.ignored("DUPLICATE_REFUND_FAILURE")
                    : EventOutcome.ignored("REFUND_ALREADY_PROCESSED");
        }
        r.markFailed();
        reversals.saveAndFlush(r);
        audit.recordAs(null, apartmentId, "REFUND_FAILED", "PAYMENT_REVERSAL", r.getId(), Map.of(
                "payment", r.getPaymentId().toString(), "amount", r.getAmount().toPlainString()));
        return EventOutcome.processed("REFUND_FAILED");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public EventOutcome chargeback(GatewayAccount ga, ProviderEvent ev) {
        UUID apartmentId = ga.getApartmentId();
        String paymentExt = required(ev, "paymentId");
        String disputeId = required(ev, "disputeId");
        if (reversals.findByApartmentIdAndTypeAndExternalRef(apartmentId, PaymentReversal.Type.CHARGEBACK, disputeId).isPresent()) {
            return EventOutcome.ignored("DUPLICATE_CHARGEBACK");
        }
        Payment p = payments.lockByExternal(apartmentId, ga.getProvider(), paymentExt)
                .orElseThrow(() -> new RetryLater("PAYMENT_NOT_YET_KNOWN"));
        BigDecimal amount = BigDecimal.valueOf(paise(ev)).movePointLeft(2).setScale(2);
        BigDecimal holdable = p.netAmount().subtract(reversals.pendingFor(apartmentId, p.getId()));
        if (!p.holdsMoney() || amount.signum() <= 0 || amount.compareTo(holdable) > 0) {
            throw new NeedsReview("CHARGEBACK_EXCEEDS_PAYMENT");
        }
        String reason = ev.data().getOrDefault("reason", "CHARGEBACK");
        PaymentReversal r = reversals.save(new PaymentReversal(apartmentId, p.getId(), PaymentReversal.Type.CHARGEBACK, amount,
                PaymentReversal.Status.PENDING, disputeId, reason.length() > 200 ? reason.substring(0, 200) : reason, null));
        applyReversal(apartmentId, p, r, null);
        return EventOutcome.processed("CHARGEBACK");
    }

    /**
     * Money effects of a processed refund or chargeback: take the amount back from credit and
     * invoices, record the outflow on the payment's account, update payment and receipt, audit.
     * Caller holds the payment row lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyReversal(UUID apartmentId, Payment p, PaymentReversal r, UUID actorId) {
        boolean chargeback = r.getType() == PaymentReversal.Type.CHARGEBACK;
        if (r.getAmount().compareTo(p.netAmount()) > 0) {
            throw new NeedsReview("REVERSAL_EXCEEDS_PAYMENT");
        }
        effects.takeBack(apartmentId, p, r.getAmount(), actorId);
        p.recordRefund(r.getAmount(), chargeback);
        r.markProcessed(clock.instant());
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        cashbook.recordRefund(apartmentId, p.getAccountId(), r.getId(), chargeback ? CashbookEntry.Kind.CHARGEBACK : CashbookEntry.Kind.REFUND,
                r.getAmount(), today, (chargeback ? "Chargeback " : "Refund ") + p.getNumber(), actorId);
        payments.saveAndFlush(p);
        reversals.saveAndFlush(r);
        receipts.syncStatus(apartmentId, p);
        audit.recordAs(actorId, apartmentId, chargeback ? "CHARGEBACK_RECORDED" : "REFUND_PROCESSED", "PAYMENT", p.getId(), Map.of(
                "number", p.getNumber(), "amount", r.getAmount().toPlainString(), "status", p.getStatus().name(),
                "externalRef", r.getExternalRef() == null ? "" : r.getExternalRef()));
    }

    // ------------------------------------------------------------------ helpers

    private static String required(ProviderEvent ev, String key) {
        String v = ev.data().get(key);
        if (v == null || v.isBlank() || v.length() > 100) {
            throw new NeedsReview("PAYLOAD_INCOMPLETE");
        }
        return v;
    }

    private static long paise(ProviderEvent ev) {
        try {
            long v = Long.parseLong(required(ev, "amountPaise"));
            if (v <= 0) {
                throw new NeedsReview("AMOUNT_INVALID");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new NeedsReview("AMOUNT_INVALID");
        }
    }
}
