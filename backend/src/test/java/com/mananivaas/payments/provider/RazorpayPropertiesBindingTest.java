package com.mananivaas.payments.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;

/** Razorpay account ids (acc_...) must survive property binding unchanged, as used in YAML secret files. */
class RazorpayPropertiesBindingTest {

    static RazorpayProperties bindYaml(Map<String, Object> flattened) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new OriginTrackedMapPropertySource("yaml", flattened));
        ConfigurationPropertySources.attach(env);
        return Binder.get(env).bind("app.payments.razorpay", RazorpayProperties.class).get();
    }

    @Test
    void bracketedAccountIdIsKeptExactly() {
        RazorpayProperties p = bindYaml(Map.of(
                "app.payments.razorpay.accounts.[acc_AbC123xyz].key-id", "rzp_test_1",
                "app.payments.razorpay.accounts.[acc_AbC123xyz].key-secret", "s",
                "app.payments.razorpay.accounts.[acc_AbC123xyz].webhook-secret", "w"));
        assertThat(p.accounts()).containsOnlyKeys("acc_AbC123xyz");
    }

    @Test
    void plainAccountIdKeyIsKeptExactlyToo() {
        RazorpayProperties p = bindYaml(Map.of(
                "app.payments.razorpay.accounts.acc_AbC123xyz.key-id", "rzp_test_1",
                "app.payments.razorpay.accounts.acc_AbC123xyz.key-secret", "s",
                "app.payments.razorpay.accounts.acc_AbC123xyz.webhook-secret", "w"));
        assertThat(p.accounts()).containsOnlyKeys("acc_AbC123xyz");
    }
}
