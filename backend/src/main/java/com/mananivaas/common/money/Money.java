package com.mananivaas.common.money;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.mananivaas.common.error.ApiException;

/** INR amounts: BigDecimal, scale 2. Calculated dues round HALF_UP (spec §4). Never float/double. */
public final class Money {
    public static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal MAX = new BigDecimal("99999999999999999.99");

    private Money() {
    }

    /** Normalizes a client-supplied amount; rejects more than 2 decimals rather than silently rounding. */
    public static BigDecimal of(BigDecimal value, String field) {
        if (value == null) {
            throw ApiException.badRequest("AMOUNT_REQUIRED", field + " is required");
        }
        if (value.stripTrailingZeros().scale() > 2) {
            throw ApiException.badRequest("AMOUNT_TOO_PRECISE", field + " may have at most 2 decimal places");
        }
        if (value.abs().compareTo(MAX) > 0) {
            throw ApiException.badRequest("AMOUNT_OUT_OF_RANGE", field + " is too large");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    public static BigDecimal positive(BigDecimal value, String field) {
        BigDecimal v = of(value, field);
        if (v.signum() <= 0) {
            throw ApiException.badRequest("AMOUNT_NOT_POSITIVE", field + " must be greater than zero");
        }
        return v;
    }

    /** For computed amounts (e.g. area x rate). */
    public static BigDecimal round(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal min(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    /** Integer paise for gateway boundaries (M3). */
    public static long toPaise(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
    }
}
