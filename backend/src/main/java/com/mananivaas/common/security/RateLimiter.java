package com.mananivaas.common.security;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.mananivaas.common.AppProperties;
import com.mananivaas.common.error.ApiException;

/**
 * Fixed-window, in-memory limiter for authentication endpoints. Single-instance only: replace with
 * a shared store before horizontal scaling (ADR-0004).
 */
@Component
public class RateLimiter {
    private static final long WINDOW_MS = 60_000;
    private static final int MAX_KEYS = 50_000;

    private record Window(long start, AtomicInteger count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int limit;

    public RateLimiter(Clock clock, AppProperties props) {
        this.clock = clock;
        this.limit = props.security().authRateLimitPerMinute();
    }

    /** Throws 429 when {@code key} exceeded the per-minute limit. */
    public void check(String key) {
        long now = clock.millis();
        if (windows.size() > MAX_KEYS) {
            windows.entrySet().removeIf(e -> now - e.getValue().start() >= WINDOW_MS);
        }
        Window w = windows.compute(key, (k, existing) ->
                existing == null || now - existing.start() >= WINDOW_MS ? new Window(now, new AtomicInteger()) : existing);
        if (w.count().incrementAndGet() > limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many attempts; try again later");
        }
    }

    /** Test hook. */
    public void reset() {
        windows.clear();
    }
}
