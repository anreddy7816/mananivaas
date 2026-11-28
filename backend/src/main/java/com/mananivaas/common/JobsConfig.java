package com.mananivaas.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.mananivaas.notifications.OutboxDispatcher;
import com.mananivaas.payments.webhook.PaymentJobs;

/**
 * Background jobs (spec §4: DB claims with SKIP LOCKED, retry with backoff, dead-letter status).
 * Disabled with {@code app.jobs.enabled=false} (integration tests call the jobs directly).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "app.jobs", name = "enabled", havingValue = "true", matchIfMissing = true)
public class JobsConfig {
    private static final Logger log = LoggerFactory.getLogger(JobsConfig.class);

    private final PaymentJobs paymentJobs;
    private final OutboxDispatcher outbox;

    public JobsConfig(PaymentJobs paymentJobs, OutboxDispatcher outbox) {
        this.paymentJobs = paymentJobs;
        this.outbox = outbox;
    }

    @Scheduled(fixedDelayString = "${app.jobs.event-retry-interval:PT30S}", initialDelayString = "PT20S")
    void retryPaymentEvents() {
        run("payment-event-retry", paymentJobs::retryDueEvents);
    }

    @Scheduled(fixedDelayString = "${app.jobs.order-reconcile-interval:PT2M}", initialDelayString = "PT40S")
    void reconcileOrders() {
        run("order-reconcile", paymentJobs::reconcileOpenOrders);
    }

    @Scheduled(fixedDelayString = "${app.jobs.outbox-interval:PT15S}", initialDelayString = "PT10S")
    void dispatchOutbox() {
        run("outbox", outbox::dispatch);
    }

    private static void run(String name, java.util.function.IntSupplier job) {
        try {
            int n = job.getAsInt();
            if (n > 0) {
                log.debug("Job {} handled {} item(s)", name, n);
            }
        } catch (RuntimeException e) {
            log.warn("Job {} failed: {}", name, e.getClass().getSimpleName());
        }
    }
}
