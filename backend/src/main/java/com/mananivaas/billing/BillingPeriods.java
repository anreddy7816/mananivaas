package com.mananivaas.billing;

import java.time.LocalDate;
import java.time.YearMonth;

import com.mananivaas.common.error.ApiException;

/** Billing periods are the first day of a local (Asia/Kolkata) month (spec §4). */
public final class BillingPeriods {
    private BillingPeriods() {
    }

    public static LocalDate requirePeriodStart(LocalDate period) {
        if (period == null) {
            throw ApiException.badRequest("PERIOD_REQUIRED", "period is required");
        }
        if (period.getDayOfMonth() != 1) {
            throw ApiException.badRequest("PERIOD_INVALID", "period must be the first day of a month (YYYY-MM-01)");
        }
        return period;
    }

    public static LocalDate periodOf(LocalDate date) {
        return date.withDayOfMonth(1);
    }

    /**
     * Due date in the period's month. A due day beyond the month's length is clamped to its last day,
     * so a due day of 30 falls on 28 Feb (29 in leap years).
     */
    public static LocalDate dueDate(LocalDate period, int dueDay) {
        if (dueDay < 1 || dueDay > 31) {
            throw new IllegalArgumentException("dueDay must be 1..31");
        }
        YearMonth ym = YearMonth.from(period);
        return ym.atDay(Math.min(dueDay, ym.lengthOfMonth()));
    }

    public static LocalDate periodEnd(LocalDate period) {
        return YearMonth.from(period).atEndOfMonth();
    }
}
