package com.mananivaas.payments.provider;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.error.ApiException;

/** Registry of configured providers, keyed by code ({@code MOCK}). Empty in production until approved. */
@Component
public class PaymentProviders {
    private final Map<String, PaymentProvider> byCode;

    public PaymentProviders(List<PaymentProvider> providers) {
        this.byCode = providers.stream().collect(Collectors.toUnmodifiableMap(PaymentProvider::code, Function.identity()));
    }

    /** Path segment form ({@code mock}) or stored form ({@code MOCK}). */
    public Optional<PaymentProvider> find(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(byCode.get(code.toUpperCase(Locale.ROOT)));
    }

    public PaymentProvider require(String code) {
        return find(code).orElseThrow(() -> ApiException.unprocessable("PROVIDER_NOT_AVAILABLE",
                "This payment provider is not enabled"));
    }

    public Optional<MockPaymentProvider> mock() {
        return find(MockPaymentProvider.CODE).map(MockPaymentProvider.class::cast);
    }

    @Configuration
    static class MockProviderConfig {
        @Bean
        @ConditionalOnProperty(prefix = "app.payments.mock", name = "enabled", havingValue = "true")
        MockPaymentProvider mockPaymentProvider(PaymentProperties props, Clock clock, ObjectMapper json) {
            return new MockPaymentProvider(props.mock().webhookSecret(), props.mock().replayTolerance(), clock, json);
        }

        /** Razorpay sandbox adapter: only when enabled and configured (test-mode keys unless the owner approved live). */
        @Bean
        @ConditionalOnProperty(prefix = "app.payments.razorpay", name = "enabled", havingValue = "true")
        RazorpayPaymentProvider razorpayPaymentProvider(RazorpayProperties props, org.springframework.web.client.RestClient.Builder builder,
                                                        ObjectMapper json, Clock clock) {
            return new RazorpayPaymentProvider(props, builder, json, clock);
        }
    }
}
