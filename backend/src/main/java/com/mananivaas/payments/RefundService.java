package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.idempotency.IdempotencyService;
import com.mananivaas.common.money.Money;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.payments.provider.MockPaymentProvider;
import com.mananivaas.payments.provider.PaymentProperties;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProviders;
import com.mananivaas.payments.webhook.WebhookService;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Provider refunds of online payments (administrator only, Idempotency-Key required).
 * <ol>
 *   <li>tx 1: lock the payment, check the refundable amount (net less pending refunds), record a
 *       PENDING reversal and audit the request;</li>
 *   <li>provider {@code refund}, outside any transaction, deduplicated by the reversal id;</li>
 *   <li>tx 2: store the provider refund id; apply effects only if the provider already reports it
 *       processed. Otherwise the {@code refund.processed} webhook applies them later.</li>
 * </ol>
 * The amount is reserved while PENDING so concurrent refunds cannot exceed what was captured.
 */
@Service
public class RefundService {
    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    public record RefundRequest(@NotNull BigDecimal amount, @NotBlank @Size(max = 500) String reason) {
    }

    public record ReversalView(UUID id, UUID paymentId, PaymentReversal.Type type, BigDecimal amount, PaymentReversal.Status status,
                               String externalRef, String reason, Instant createdAt, Instant processedAt) {
    }

    public record Requested(UUID reversalId) {
    }

    private final PaymentRepository payments;
    private final PaymentReversalRepository reversals;
    private final GatewayAccountRepository gateways;
    private final PaymentProviders providers;
    private final PaymentProperties props;
    private final OnlinePaymentService online;
    private final IdempotencyService idempotency;
    private final TenantAccess access;
    private final AuditService audit;
    private final ObjectProvider<WebhookService> webhooks;
    private final TransactionTemplate tx;

    public RefundService(PaymentRepository payments, PaymentReversalRepository reversals, GatewayAccountRepository gateways,
                         PaymentProviders providers, PaymentProperties props, OnlinePaymentService online,
                         IdempotencyService idempotency, TenantAccess access, AuditService audit,
                         ObjectProvider<WebhookService> webhooks, PlatformTransactionManager txManager) {
        this.payments = payments;
        this.reversals = reversals;
        this.gateways = gateways;
        this.providers = providers;
        this.props = props;
        this.online = online;
        this.idempotency = idempotency;
        this.access = access;
        this.audit = audit;
        this.webhooks = webhooks;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Not transactional on purpose: see class comment. */
    public ReversalView refund(UUID apartmentId, UUID paymentId, RefundRequest req, String idempotencyKey) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_REFUND);
        IdempotencyService.requireKey(idempotencyKey);
        BigDecimal amount = Money.positive(req.amount(), "amount");
        String reason = req.reason().trim();

        Requested requested = tx.execute(s -> idempotency.execute(apartmentId, "payments.refund." + paymentId, idempotencyKey, req,
                Requested.class, () -> {
                    Payment p = payments.lockOne(apartmentId, paymentId).orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND"));
                    if (p.getMethod() != Payment.Method.ONLINE) {
                        throw ApiException.unprocessable("REFUND_ONLINE_ONLY", "Only online payments can be refunded through the provider");
                    }
                    if (!p.holdsMoney()) {
                        throw ApiException.unprocessable("INVALID_PAYMENT_STATE", "This payment has nothing left to refund");
                    }
                    BigDecimal refundable = p.netAmount().subtract(reversals.pendingFor(apartmentId, p.getId()));
                    if (amount.compareTo(refundable) > 0) {
                        throw ApiException.unprocessable("REFUND_EXCEEDS_REFUNDABLE",
                                "At most " + refundable.toPlainString() + " can be refunded");
                    }
                    PaymentReversal r = reversals.save(new PaymentReversal(apartmentId, p.getId(), PaymentReversal.Type.REFUND, amount,
                            PaymentReversal.Status.PENDING, null, reason, actor.userId()));
                    audit.record(apartmentId, "REFUND_REQUESTED", "PAYMENT", p.getId(), Map.of(
                            "number", p.getNumber(), "amount", amount.toPlainString(), "reason", reason));
                    return new Requested(r.getId());
                }));
        UUID reversalId = requested.reversalId();
        PaymentReversal current = tx.execute(s -> reversals.findByApartmentIdAndId(apartmentId, reversalId).orElseThrow());
        if (current.getExternalRef() == null && current.getStatus() == PaymentReversal.Status.PENDING) {
            Payment p = tx.execute(s -> payments.findByApartmentIdAndId(apartmentId, paymentId).orElseThrow());
            GatewayAccount ga = tx.execute(s -> gateways.findByApartmentIdAndProviderAndStatus(apartmentId, p.getProvider(),
                    GatewayAccount.Status.ACTIVE).or(() -> gateways.findByApartmentIdOrderByCreatedAt(apartmentId).stream()
                    .filter(g -> g.getProvider().equals(p.getProvider())).findFirst()).orElseThrow());
            PaymentProvider provider = providers.require(p.getProvider());
            PaymentProvider.RefundResult result;
            try {
                result = provider.refund(ga.getMerchantRef(), p.getExternalPaymentId(), Money.toPaise(amountOf(current)), reversalId.toString());
            } catch (RuntimeException e) {
                log.warn("Provider refund call failed for reversal {}: {}", reversalId, e.getClass().getSimpleName());
                tx.executeWithoutResult(s -> {
                    PaymentReversal r = reversals.findByApartmentIdAndId(apartmentId, reversalId).orElseThrow();
                    if (r.getStatus() == PaymentReversal.Status.PENDING && r.getExternalRef() == null) {
                        r.markFailed();
                        reversals.saveAndFlush(r);
                        audit.record(apartmentId, "REFUND_FAILED", "PAYMENT_REVERSAL", r.getId(), Map.of("stage", "PROVIDER_CALL"));
                    }
                });
                throw ApiException.unprocessable("PROVIDER_REFUND_FAILED", "The provider did not accept the refund; nothing was refunded");
            }
            tx.executeWithoutResult(s -> {
                PaymentReversal r = reversals.findByApartmentIdAndId(apartmentId, reversalId).orElseThrow();
                if (r.getExternalRef() == null) {
                    r.attachExternal(result.externalRefundId());
                    reversals.saveAndFlush(r);
                }
                if (result.state() == PaymentProvider.RefundState.PROCESSED && r.getStatus() == PaymentReversal.Status.PENDING) {
                    online.applyReversal(apartmentId, payments.lockOne(apartmentId, paymentId).orElseThrow(), r, actor.userId());
                }
            });
            if (result.state() == PaymentProvider.RefundState.PENDING && props.mock().autoCompleteRefunds()
                    && provider instanceof MockPaymentProvider mock) {
                // Local development / tests only: the mock gateway confirms the refund via its webhook.
                MockPaymentProvider.SignedWebhook hook = mock.finishRefund(result.externalRefundId(), true);
                webhooks.getObject().receive(mock.code(), hook.body(), hook.headers());
            }
        }
        return tx.execute(s -> view(reversals.findByApartmentIdAndId(apartmentId, reversalId).orElseThrow()));
    }

    @Transactional(readOnly = true)
    public List<ReversalView> list(UUID apartmentId, UUID paymentId) {
        access.require(apartmentId, Permission.BILLING_READ);
        return reversals.findByApartmentIdAndPaymentIdOrderByCreatedAt(apartmentId, paymentId).stream().map(RefundService::view).toList();
    }

    private static BigDecimal amountOf(PaymentReversal r) {
        return r.getAmount();
    }

    static ReversalView view(PaymentReversal r) {
        return new ReversalView(r.getId(), r.getPaymentId(), r.getType(), r.getAmount(), r.getStatus(), r.getExternalRef(),
                r.getReason(), r.getCreatedAt(), r.getProcessedAt());
    }
}
