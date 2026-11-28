package com.mananivaas.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.money.Money;

class BillingLogicTest {

    @ParameterizedTest
    @CsvSource({
            "2026-02-01, 10, 2026-02-10",
            "2026-02-01, 28, 2026-02-28",
            "2026-02-01, 30, 2026-02-28",   // clamped to month end
            "2028-02-01, 31, 2028-02-29",   // leap year
            "2026-04-01, 31, 2026-04-30",
            "2026-12-01, 31, 2026-12-31",
            "2026-11-01, 1,  2026-11-01"
    })
    void dueDatesClampToMonthLength(LocalDate period, int dueDay, LocalDate expected) {
        assertThat(BillingPeriods.dueDate(period, dueDay)).isEqualTo(expected);
    }

    @Test
    void periodMustBeFirstOfMonth() {
        assertThat(BillingPeriods.requirePeriodStart(LocalDate.of(2026, 11, 1))).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThatThrownBy(() -> BillingPeriods.requirePeriodStart(LocalDate.of(2026, 11, 2)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("PERIOD_INVALID");
    }

    @Test
    void fixedRuleChargesTheFixedAmount() {
        BillingRule r = new BillingRule(UUID.randomUUID(), BillingRule.Calculation.FIXED, new BigDecimal("2500.00"), null, 10,
                LocalDate.of(2026, 1, 1), 1, null);
        assertThat(r.chargeFor(null)).isEqualByComparingTo("2500.00");
        assertThat(r.chargeFor(new BigDecimal("1234.5"))).isEqualByComparingTo("2500.00");
    }

    @Test
    void areaRuleRoundsHalfUpToPaise() {
        BillingRule r = new BillingRule(UUID.randomUUID(), BillingRule.Calculation.AREA, null, new BigDecimal("2.1250"), 10,
                LocalDate.of(2026, 1, 1), 1, null);
        // 1001 * 2.125 = 2127.125 -> 2127.13 (HALF_UP)
        assertThat(r.chargeFor(new BigDecimal("1001"))).isEqualTo(new BigDecimal("2127.13"));
        // 1000.50 * 2.125 = 2126.0625 -> 2126.06
        assertThat(r.chargeFor(new BigDecimal("1000.50"))).isEqualTo(new BigDecimal("2126.06"));
        assertThat(r.chargeFor(null)).isNull();
    }

    @Test
    void ruleCoverage() {
        BillingRule r = new BillingRule(UUID.randomUUID(), BillingRule.Calculation.FIXED, new BigDecimal("1"), null, 5,
                LocalDate.of(2026, 3, 1), 1, null);
        assertThat(r.covers(LocalDate.of(2026, 2, 1))).isFalse();
        assertThat(r.covers(LocalDate.of(2026, 3, 1))).isTrue();
        r.closeAt(LocalDate.of(2026, 5, 31));
        assertThat(r.covers(LocalDate.of(2026, 5, 1))).isTrue();
        assertThat(r.covers(LocalDate.of(2026, 6, 1))).isFalse();
    }

    private static Invoice invoice(String total) {
        return new Invoice(UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 11, 1), Invoice.Type.MAINTENANCE, "INV-000001",
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 10), new BigDecimal(total), "{}", null, null, null);
    }

    @Test
    void invoiceStatusFollowsPaymentsAndAdjustments() {
        Invoice i = invoice("2500.00");
        assertThat(i.getStatus()).isEqualTo(Invoice.Status.ISSUED);
        i.applyPayment(new BigDecimal("1000.00"));
        assertThat(i.getStatus()).isEqualTo(Invoice.Status.PARTIALLY_PAID);
        assertThat(i.outstanding()).isEqualByComparingTo("1500.00");
        i.applyAdjustment(new BigDecimal("-500.00")); // credit
        assertThat(i.outstanding()).isEqualByComparingTo("1000.00");
        i.applyPayment(new BigDecimal("1000.00"));
        assertThat(i.getStatus()).isEqualTo(Invoice.Status.PAID);
        i.reversePayment(new BigDecimal("1000.00"));
        assertThat(i.getStatus()).isEqualTo(Invoice.Status.PARTIALLY_PAID);
        assertThat(i.getTotal()).isEqualByComparingTo("2500.00"); // original never changes
    }

    @Test
    void invoiceRejectsOverpaymentAndExcessCredit() {
        Invoice i = invoice("2500.00");
        assertThatThrownBy(() -> i.applyPayment(new BigDecimal("2500.01")))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("ALLOCATION_EXCEEDS_OUTSTANDING");
        i.applyPayment(new BigDecimal("2000.00"));
        assertThatThrownBy(() -> i.applyAdjustment(new BigDecimal("-600.00")))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("ADJUSTMENT_EXCEEDS_OUTSTANDING");
        i.applyAdjustment(new BigDecimal("300.00")); // debit (e.g. approved extra charge)
        assertThat(i.outstanding()).isEqualByComparingTo("800.00");
    }

    @Test
    void moneyRejectsExcessPrecisionAndConvertsToPaise() {
        assertThat(Money.of(new BigDecimal("2500"), "a")).isEqualTo(new BigDecimal("2500.00"));
        assertThat(Money.of(new BigDecimal("2500.500"), "a")).isEqualTo(new BigDecimal("2500.50"));
        assertThatThrownBy(() -> Money.of(new BigDecimal("0.001"), "a")).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("AMOUNT_TOO_PRECISE");
        assertThatThrownBy(() -> Money.positive(new BigDecimal("0"), "a")).isInstanceOf(ApiException.class);
        assertThat(Money.toPaise(new BigDecimal("2500.75"))).isEqualTo(250075L);
        assertThat(Money.round(new BigDecimal("0.005"))).isEqualTo(new BigDecimal("0.01"));
    }
}
