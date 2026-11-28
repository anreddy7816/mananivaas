package com.mananivaas.payments.provider;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code app.payments.razorpay.*}. Each society has its own Razorpay account (its own KYC, settling to its
 * own bank account — spec §7), configured here by its Razorpay account id ({@code acc_...}). Values come
 * from environment variables / a secret manager, never from the database or the repository.
 *
 * <pre>
 * app.payments.razorpay.enabled=true
 * app.payments.razorpay.accounts.acc_XXXX.key-id=${RZP_ACC_XXXX_KEY_ID}
 * app.payments.razorpay.accounts.acc_XXXX.key-secret=${RZP_ACC_XXXX_KEY_SECRET}
 * app.payments.razorpay.accounts.acc_XXXX.webhook-secret=${RZP_ACC_XXXX_WEBHOOK_SECRET}
 * </pre>
 * Only test-mode keys ({@code rzp_test_...}) are accepted unless {@code live-approved=true} is set after
 * the owner's approval (spec §0/§11 M7).
 */
@ConfigurationProperties(prefix = "app.payments.razorpay")
public record RazorpayProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("https://api.razorpay.com/v1") String baseUrl,
        @DefaultValue("false") boolean liveApproved,
        @DefaultValue("PT10S") Duration timeout,
        /** Business name shown in Razorpay Checkout. */
        @DefaultValue("MyApartment") String checkoutName,
        Map<String, Account> accounts) {

    public record Account(String keyId, String keySecret, String webhookSecret) {
    }
}
