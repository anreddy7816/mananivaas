package com.mananivaas.common.security;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.mananivaas.common.AppProperties;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.Tokens;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Rate limiter shared by all backend instances (ADR-0014), stored in PostgreSQL ({@code rate_limit_buckets}).
 *
 * <ul>
 *   <li>Sliding-window estimate over per-minute counters: {@code current + previous × (unelapsed share of the minute)},
 *       which avoids the double burst of a plain fixed window at minute boundaries.</li>
 *   <li>Keys are stored as SHA-256 hashes (they may contain emails or mobile numbers).</li>
 *   <li>Counters use a small dedicated connection pool with auto-commit, outside any business transaction: an increment
 *       is never rolled back with a failed login, and a login flood cannot starve the main pool (no thread ever
 *       waits for a second connection from the pool it already holds one of).</li>
 * </ul>
 */
@Component
public class RateLimiter implements DisposableBean {
    static final Duration WINDOW = Duration.ofMinutes(1);

    private final HikariDataSource pool;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final int defaultLimit;

    public RateLimiter(DataSourceProperties dataSource, Clock clock, AppProperties props) {
        this.pool = dataSource.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setPoolName("rate-limit");
        pool.setMaximumPoolSize(4);
        pool.setMinimumIdle(1);
        pool.setConnectionTimeout(5_000);
        pool.setAutoCommit(true);
        this.jdbc = new JdbcTemplate(pool);
        this.clock = clock;
        this.defaultLimit = props.security().authRateLimitPerMinute();
    }

    /** Throws 429 when {@code key} exceeded the authentication limit per minute. */
    public void check(String key) {
        check(key, defaultLimit);
    }

    /** Throws 429 when {@code key} exceeded {@code limitPerMinute}. */
    public void check(String key, int limitPerMinute) {
        if (estimate(key) > limitPerMinute) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many attempts; try again later");
        }
    }

    /** Counts one hit and returns the sliding-window estimate including it. */
    double estimate(String key) {
        Instant now = clock.instant();
        long windowMs = WINDOW.toMillis();
        long startMs = Math.floorDiv(now.toEpochMilli(), windowMs) * windowMs;
        Timestamp current = new Timestamp(startMs);
        Timestamp previous = new Timestamp(startMs - windowMs);
        String hash = Tokens.sha256(key);
        Integer[] hits = jdbc.queryForObject("""
                WITH cur AS (
                    INSERT INTO rate_limit_buckets (key_hash, window_start, hits) VALUES (?, ?, 1)
                    ON CONFLICT (key_hash, window_start) DO UPDATE SET hits = rate_limit_buckets.hits + 1
                    RETURNING hits)
                SELECT (SELECT hits FROM cur),
                       COALESCE((SELECT hits FROM rate_limit_buckets WHERE key_hash = ? AND window_start = ?), 0)
                """, (rs, i) -> new Integer[] {rs.getInt(1), rs.getInt(2)}, hash, current, hash, previous);
        double elapsed = (double) (now.toEpochMilli() - startMs) / windowMs;
        return hits[0] + hits[1] * (1.0 - elapsed);
    }

    /** Deletes counters no longer needed (anything older than the previous window). @return rows removed */
    public int purge() {
        return jdbc.update("DELETE FROM rate_limit_buckets WHERE window_start < ?",
                Timestamp.from(clock.instant().minus(WINDOW.multipliedBy(3))));
    }

    /** Test hook. */
    public void reset() {
        jdbc.update("DELETE FROM rate_limit_buckets");
    }

    @Override
    public void destroy() {
        pool.close();
    }
}
