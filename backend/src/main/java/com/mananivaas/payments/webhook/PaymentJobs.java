package com.mananivaas.payments.webhook;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.mananivaas.common.util.Tokens;
import com.mananivaas.payments.GatewayAccount;
import com.mananivaas.payments.GatewayAccountRepository;
import com.mananivaas.payments.OnlinePaymentService;
import com.mananivaas.payments.PaymentOrder;
import com.mananivaas.payments.PaymentOrderRepository;
import com.mananivaas.payments.PaymentRepository;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProvider.ProviderEvent;
import com.mananivaas.payments.provider.PaymentProviders;

/**
 * Scheduled recovery work (spec §7): retry due provider events, and check open orders with the
 * provider so a lost or delayed webhook cannot leave captured money unrecorded. Safe on several
 * instances: events are claimed with SKIP LOCKED and every handler is idempotent. Scheduling is
 * wired in {@code JobsConfig}; tests call these methods directly.
 */
@Component
public class PaymentJobs {
    private static final Logger log = LoggerFactory.getLogger(PaymentJobs.class);
    static final Duration RECHECK_AFTER = Duration.ofMinutes(10);
    static final Duration RECHECK_FOR = Duration.ofDays(2);

    private final WebhookService webhooks;
    private final PaymentOrderRepository orders;
    private final PaymentRepository payments;
    private final GatewayAccountRepository gateways;
    private final PaymentProviders providers;
    private final OnlinePaymentService online;
    private final TransactionTemplate tx;
    private final Clock clock;

    public PaymentJobs(WebhookService webhooks, PaymentOrderRepository orders, PaymentRepository payments,
                       GatewayAccountRepository gateways, PaymentProviders providers, OnlinePaymentService online,
                       PlatformTransactionManager txManager, Clock clock) {
        this.webhooks = webhooks;
        this.orders = orders;
        this.payments = payments;
        this.gateways = gateways;
        this.providers = providers;
        this.online = online;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /** @return number of events attempted */
    public int retryDueEvents() {
        List<UUID> due = webhooks.dueEvents(50);
        due.forEach(webhooks::process);
        return due.size();
    }

    /** @return number of orders checked */
    public int reconcileOpenOrders() {
        Instant now = clock.instant();
        List<Object[]> stale = orders.staleOpenOrders(now.minus(RECHECK_AFTER), PageRequest.of(0, 50));
        int checked = 0;
        for (Object[] row : stale) {
            UUID apartmentId = (UUID) row[0];
            UUID orderId = (UUID) row[1];
            try {
                if (reconcileOrder(apartmentId, orderId, now)) {
                    checked++;
                }
            } catch (RuntimeException e) {
                log.warn("Order reconciliation failed for {}: {}", orderId, e.getClass().getSimpleName());
            }
        }
        return checked;
    }

    /** Asks the provider about one order; records missed captures through the normal event pipeline. */
    public boolean reconcileOrder(UUID apartmentId, UUID orderId, Instant now) {
        PaymentOrder order = tx.execute(s -> orders.findByApartmentIdAndId(apartmentId, orderId).orElse(null));
        if (order == null || order.getExternalOrderId() == null || order.getCreatedAt().isBefore(now.minus(RECHECK_FOR))) {
            if (order != null && order.getStatus() != PaymentOrder.Status.PAID && order.getCreatedAt().isBefore(now.minus(RECHECK_FOR))) {
                tx.executeWithoutResult(s -> online.expire(apartmentId, orderId));
            }
            return false;
        }
        GatewayAccount ga = tx.execute(s -> gateways.findByApartmentIdAndId(apartmentId, order.getGatewayAccountId()).orElseThrow());
        PaymentProvider provider = providers.find(order.getProvider()).orElse(null);
        if (provider == null) {
            return false;
        }
        PaymentProvider.ProviderOrder po = provider.fetchOrder(ga.getMerchantRef(), order.getExternalOrderId());
        if (po == null) {
            return true;
        }
        boolean captured = false;
        for (PaymentProvider.ProviderPayment pp : po.payments()) {
            if (pp.state() != PaymentProvider.PaymentState.CAPTURED) {
                continue;
            }
            captured = true;
            boolean known = Boolean.TRUE.equals(tx.execute(s ->
                    payments.findByApartmentIdAndProviderAndExternalPaymentId(apartmentId, order.getProvider(), pp.externalPaymentId()).isPresent()));
            if (!known) {
                Map<String, String> data = new LinkedHashMap<>();
                data.put("orderId", pp.externalOrderId());
                data.put("paymentId", pp.externalPaymentId());
                data.put("amountPaise", Long.toString(pp.amountPaise()));
                data.put("currency", pp.currency());
                ProviderEvent ev = new ProviderEvent("reconcile:" + pp.externalPaymentId(), ProviderEvent.PAYMENT_CAPTURED,
                        ga.getMerchantRef(), now, data);
                webhooks.store(order.getProvider(), ev, Tokens.sha256(ev.toString()), WebhookService.Source.RECONCILIATION)
                        .ifPresent(webhooks::process);
                log.info("Recovered missed capture for order {}", order.getNumber());
            }
        }
        if (!captured && po.state() == PaymentProvider.OrderState.EXPIRED) {
            tx.executeWithoutResult(s -> online.expire(apartmentId, orderId));
        }
        return true;
    }
}
