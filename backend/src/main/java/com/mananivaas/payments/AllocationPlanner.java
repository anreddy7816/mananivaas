package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.money.Money;

/**
 * Pure allocation logic. Default is oldest-first (due date, then period, then number); any remainder
 * becomes unallocated advance credit. Explicit allocations are validated, never silently changed.
 */
public final class AllocationPlanner {

    /** An invoice open for allocation; {@code available} = outstanding minus amounts already planned elsewhere. */
    public record OpenInvoice(UUID invoiceId, String number, LocalDate dueDate, LocalDate period, BigDecimal available) {
    }

    public record Line(UUID invoiceId, String number, BigDecimal amount) {
    }

    public record Plan(List<Line> lines, BigDecimal allocated, BigDecimal advance) {
    }

    private static final Comparator<OpenInvoice> OLDEST_FIRST = Comparator.comparing(OpenInvoice::dueDate)
            .thenComparing(OpenInvoice::period).thenComparing(OpenInvoice::number);

    private AllocationPlanner() {
    }

    public static Plan oldestFirst(BigDecimal amount, List<OpenInvoice> open) {
        List<OpenInvoice> sorted = new ArrayList<>(open);
        sorted.sort(OLDEST_FIRST);
        BigDecimal remaining = amount;
        List<Line> lines = new ArrayList<>();
        for (OpenInvoice inv : sorted) {
            if (remaining.signum() == 0) {
                break;
            }
            if (inv.available().signum() <= 0) {
                continue;
            }
            BigDecimal take = Money.min(remaining, inv.available());
            lines.add(new Line(inv.invoiceId(), inv.number(), take));
            remaining = remaining.subtract(take);
        }
        return new Plan(lines, amount.subtract(remaining), remaining);
    }

    /** Validates client-chosen allocations against the open invoices of the same flat. */
    public static Plan explicit(BigDecimal amount, Map<UUID, BigDecimal> requested, List<OpenInvoice> open) {
        Map<UUID, OpenInvoice> byId = new LinkedHashMap<>();
        open.forEach(o -> byId.put(o.invoiceId(), o));
        List<Line> lines = new ArrayList<>();
        BigDecimal total = Money.ZERO;
        Set<UUID> seen = new HashSet<>();
        for (Map.Entry<UUID, BigDecimal> e : requested.entrySet()) {
            OpenInvoice inv = byId.get(e.getKey());
            if (inv == null || !seen.add(e.getKey())) {
                throw ApiException.unprocessable("ALLOCATION_INVOICE_INVALID",
                        "Allocations must reference distinct open invoices of this flat");
            }
            BigDecimal amt = Money.positive(e.getValue(), "allocation amount");
            if (amt.compareTo(inv.available()) > 0) {
                throw ApiException.unprocessable("ALLOCATION_EXCEEDS_OUTSTANDING",
                        "Allocation to " + inv.number() + " exceeds its outstanding " + inv.available().toPlainString());
            }
            lines.add(new Line(inv.invoiceId(), inv.number(), amt));
            total = total.add(amt);
        }
        if (total.compareTo(amount) > 0) {
            throw ApiException.unprocessable("ALLOCATION_EXCEEDS_PAYMENT", "Allocations exceed the payment amount");
        }
        return new Plan(lines, total, amount.subtract(total));
    }
}
