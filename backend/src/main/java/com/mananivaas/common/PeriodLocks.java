package com.mananivaas.common;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.mananivaas.common.error.ApiException;

/**
 * Once a month's statement is locked or published, no cash movement may be dated inside it (spec §2:
 * lock, publish, reopen with reason). Only completed months can be locked, so "today" is always open.
 * <ul>
 *   <li>User-entered dates in a locked month are rejected ({@code 422 PERIOD_LOCKED}).</li>
 *   <li>Provider events (captures, settlements) dated in a locked month are booked on today's date,
 *       because the money is real and cannot be refused.</li>
 * </ul>
 */
@Component
public class PeriodLocks {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PeriodLocks(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public boolean isLocked(UUID apartmentId, LocalDate date) {
        Boolean locked = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM monthly_statements
                               WHERE apartment_id = ? AND period = ? AND status IN ('LOCKED', 'PUBLISHED'))
                """, Boolean.class, apartmentId, date.withDayOfMonth(1));
        return Boolean.TRUE.equals(locked);
    }

    public void requireOpen(UUID apartmentId, LocalDate date) {
        if (isLocked(apartmentId, date)) {
            throw ApiException.unprocessable("PERIOD_LOCKED",
                    "The statement for " + date.withDayOfMonth(1) + " is locked; use a date in an open month or reopen the statement");
        }
    }

    /** For system events: the given date if its month is open, otherwise today. */
    public LocalDate openDate(UUID apartmentId, LocalDate date) {
        return isLocked(apartmentId, date) ? LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE)) : date;
    }
}
