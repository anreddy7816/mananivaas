package com.mananivaas.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.AppProperties;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;

/** Shared, database-backed rate limiting (ADR-0014). Test profile limit: 20 per minute. */
class RateLimiterIT extends AbstractIntegrationTest {

    @Autowired
    DataSourceProperties dataSource;
    @Autowired
    AppProperties props;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;

    RateLimiter instance(Clock clock) {
        return new RateLimiter(dataSource, clock, props);
    }

    @Test
    void limitIsSharedAcrossInstances() {
        RateLimiter a = instance(Clock.systemUTC());
        RateLimiter b = instance(Clock.systemUTC());
        try {
            for (int i = 0; i < 20; i++) {
                (i % 2 == 0 ? a : b).check("login-ip:198.51.100.7");
            }
            assertThatThrownBy(() -> a.check("login-ip:198.51.100.7")).isInstanceOf(ApiException.class)
                    .extracting("code").isEqualTo("RATE_LIMITED");
            assertThatThrownBy(() -> b.check("login-ip:198.51.100.7")).isInstanceOf(ApiException.class);
            b.check("login-ip:198.51.100.8"); // other keys unaffected
        } finally {
            a.destroy();
            b.destroy();
        }
    }

    @Test
    void slidingWindowCarriesOverThePreviousMinuteAndPurgeDropsOldCounters() {
        Instant start = Instant.parse("2026-11-28T10:00:30Z");
        RateLimiter late = instance(Clock.fixed(start, ZoneOffset.UTC));
        RateLimiter next = instance(Clock.fixed(start.plusSeconds(45), ZoneOffset.UTC)); // 15 s into the next minute
        try {
            for (int i = 0; i < 20; i++) {
                late.check("k");
            }
            // 20 hits last minute, 75 % of that window still counts: 1 + 15 = 16
            assertThat(next.estimate("k")).isCloseTo(16.0, within(0.01));
            for (int i = 0; i < 4; i++) {
                next.check("k");
            } // estimate now 20
            assertThatThrownBy(() -> next.check("k")).isInstanceOf(ApiException.class);

            RateLimiter later = instance(Clock.fixed(start.plusSeconds(600), ZoneOffset.UTC));
            assertThat(later.purge()).isEqualTo(2);
            later.destroy();
        } finally {
            late.destroy();
            next.destroy();
        }
    }

    @Test
    void failedLoginsCountEvenThoughTheirTransactionRollsBackAndKeysAreHashed() throws Exception {
        Fixtures.Society s = fixtures.society("RL-A");
        String email = s.admin().getEmail();
        int last = 0;
        for (int i = 0; i < 21; i++) {
            last = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("identifier", email, "password", "wrong-password-" + i))))
                    .andReturn().getResponse().getStatus();
        }
        assertThat(last).isEqualTo(429);
        List<String> keys = jdbc.queryForList("SELECT key_hash FROM rate_limit_buckets", String.class);
        assertThat(keys).isNotEmpty().allMatch(k -> k.matches("^[0-9a-f]{64}$")).noneMatch(k -> k.contains("@"));
    }
}
