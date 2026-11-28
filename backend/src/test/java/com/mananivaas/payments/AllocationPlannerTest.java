package com.mananivaas.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.payments.AllocationPlanner.OpenInvoice;

class AllocationPlannerTest {
    private final OpenInvoice sep = inv("INV-000003", "2026-09-10", "2026-09-01", "2500.00");
    private final OpenInvoice arrears = inv("INV-000001", "2026-08-31", "2026-08-01", "5000.00");
    private final OpenInvoice oct = inv("INV-000005", "2026-10-10", "2026-10-01", "2500.00");

    private static OpenInvoice inv(String number, String due, String period, String available) {
        return new OpenInvoice(UUID.randomUUID(), number, LocalDate.parse(due), LocalDate.parse(period), new BigDecimal(available));
    }

    @Test
    void allocatesOldestFirstRegardlessOfInputOrder() {
        var plan = AllocationPlanner.oldestFirst(new BigDecimal("6000.00"), List.of(oct, sep, arrears));
        assertThat(plan.lines()).extracting(AllocationPlanner.Line::number).containsExactly("INV-000001", "INV-000003");
        assertThat(plan.lines().get(0).amount()).isEqualByComparingTo("5000.00");
        assertThat(plan.lines().get(1).amount()).isEqualByComparingTo("1000.00"); // partial
        assertThat(plan.advance()).isEqualByComparingTo("0.00");
    }

    @Test
    void remainderBecomesAdvanceCredit() {
        var plan = AllocationPlanner.oldestFirst(new BigDecimal("12000.00"), List.of(oct, sep, arrears));
        assertThat(plan.allocated()).isEqualByComparingTo("10000.00");
        assertThat(plan.advance()).isEqualByComparingTo("2000.00");
        var noInvoices = AllocationPlanner.oldestFirst(new BigDecimal("2500.00"), List.of());
        assertThat(noInvoices.lines()).isEmpty();
        assertThat(noInvoices.advance()).isEqualByComparingTo("2500.00");
    }

    @Test
    void skipsInvoicesFullyPlannedByOtherPendingPayments() {
        OpenInvoice taken = new OpenInvoice(UUID.randomUUID(), "INV-000000", LocalDate.parse("2026-07-10"), LocalDate.parse("2026-07-01"),
                new BigDecimal("0.00"));
        var plan = AllocationPlanner.oldestFirst(new BigDecimal("100.00"), List.of(taken, sep));
        assertThat(plan.lines()).extracting(AllocationPlanner.Line::number).containsExactly("INV-000003");
    }

    @Test
    void explicitAllocationsAreValidatedNotAdjusted() {
        Map<UUID, BigDecimal> ok = new LinkedHashMap<>();
        ok.put(oct.invoiceId(), new BigDecimal("2500.00"));
        var plan = AllocationPlanner.explicit(new BigDecimal("3000.00"), ok, List.of(oct, sep, arrears));
        assertThat(plan.lines()).hasSize(1);
        assertThat(plan.advance()).isEqualByComparingTo("500.00");

        Map<UUID, BigDecimal> tooMuch = Map.of(oct.invoiceId(), new BigDecimal("2500.01"));
        assertThatThrownBy(() -> AllocationPlanner.explicit(new BigDecimal("3000.00"), tooMuch, List.of(oct)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("ALLOCATION_EXCEEDS_OUTSTANDING");

        Map<UUID, BigDecimal> overPayment = new LinkedHashMap<>();
        overPayment.put(oct.invoiceId(), new BigDecimal("2500.00"));
        overPayment.put(sep.invoiceId(), new BigDecimal("2500.00"));
        assertThatThrownBy(() -> AllocationPlanner.explicit(new BigDecimal("3000.00"), overPayment, List.of(oct, sep)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("ALLOCATION_EXCEEDS_PAYMENT");

        Map<UUID, BigDecimal> foreign = Map.of(UUID.randomUUID(), new BigDecimal("1.00"));
        assertThatThrownBy(() -> AllocationPlanner.explicit(new BigDecimal("3000.00"), foreign, List.of(oct)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("ALLOCATION_INVOICE_INVALID");
    }

    @Test
    void referencesAreNormalizedForDuplicateDetection() {
        assertThat(PaymentService.normalizeReference(" utr 1234-5678 ")).isEqualTo("UTR12345678");
    }
}
