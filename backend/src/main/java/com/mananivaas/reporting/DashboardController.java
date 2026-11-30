package com.mananivaas.reporting;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.billing.BillingPeriods;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Screen 7 summary for admins/treasurers. Every figure is computed from invoices, payments and the
 * cashbook; bank/cash balances come only from cashbook entries (spec §5). No figure is cached or faked.
 */
@Tag(name = "Dashboard")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/dashboard")
public class DashboardController {

    public record AccountBalance(UUID id, String name, String type, BigDecimal balance) {
    }

    public record Dashboard(LocalDate period, int flats, int invoicesInPeriod, BigDecimal billedInPeriod,
                            BigDecimal collectedAgainstPeriod, BigDecimal outstandingInPeriod, BigDecimal arrears,
                            BigDecimal totalOutstanding, BigDecimal advanceCredit, BigDecimal receiptsInPeriod,
                            long pendingConfirmations, BigDecimal pendingAmount, BigDecimal cashBalance,
                            BigDecimal bankBalance, BigDecimal clearingBalance, List<AccountBalance> accounts,
                            ReconciliationWarnings reconciliation, BigDecimal expensesPaidInPeriod, BigDecimal unpaidCommitments,
                            long expensesAwaitingApproval) {
    }

    /** Items needing a treasurer's attention; counts only, no personal data. */
    public record ReconciliationWarnings(long unmatchedBankLines, long settlementDiscrepancies, long paymentEventsNeedingReview,
                                         long staleOnlineOrders, long pendingRefunds) {
        public long total() {
            return unmatchedBankLines + settlementDiscrepancies + paymentEventsNeedingReview + staleOnlineOrders + pendingRefunds;
        }
    }

    private final TenantAccess access;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public DashboardController(TenantAccess access, JdbcTemplate jdbc, Clock clock) {
        this.access = access;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Operation(summary = "Get the financial summary",
            description = "`period` is the first day of a month and defaults to the current month in India.")
    @ApiPermission(Permission.BILLING_READ)
    @GetMapping
    @Transactional(readOnly = true)
    public Dashboard get(@PathVariable UUID apartmentId,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate period) {
        access.require(apartmentId, Permission.BILLING_READ);
        LocalDate p = period == null ? BillingPeriods.periodOf(LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE)))
                : BillingPeriods.requirePeriodStart(period);
        LocalDate end = BillingPeriods.periodEnd(p);

        Map<String, Object> inv = jdbc.queryForMap("""
                SELECT COUNT(*) FILTER (WHERE type = 'MAINTENANCE' AND period = ?) AS n,
                       COALESCE(SUM(total + adjustments_total) FILTER (WHERE type = 'MAINTENANCE' AND period = ?), 0) AS billed,
                       COALESCE(SUM(paid_total) FILTER (WHERE type = 'MAINTENANCE' AND period = ?), 0) AS collected,
                       COALESCE(SUM(total + adjustments_total - paid_total) FILTER (WHERE type = 'MAINTENANCE' AND period = ?), 0) AS current_out,
                       COALESCE(SUM(total + adjustments_total - paid_total) FILTER (WHERE period < ? OR type = 'ARREARS'), 0) AS arrears,
                       COALESCE(SUM(total + adjustments_total - paid_total), 0) AS total_out
                FROM invoices WHERE apartment_id = ?
                """, p, p, p, p, p, apartmentId);
        Map<String, Object> pay = jdbc.queryForMap("""
                SELECT COALESCE(SUM(unallocated_amount) FILTER (WHERE status IN ('CONFIRMED', 'PARTIALLY_REFUNDED')), 0) AS credit,
                       COUNT(*) FILTER (WHERE status = 'PENDING_CONFIRMATION') AS pending,
                       COALESCE(SUM(amount) FILTER (WHERE status = 'PENDING_CONFIRMATION'), 0) AS pending_amount
                FROM payments WHERE apartment_id = ?
                """, apartmentId);
        BigDecimal receipts = jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM cashbook_entries
                WHERE apartment_id = ? AND event_kind IN ('RECEIPT', 'RECEIPT_REVERSAL', 'REFUND', 'CHARGEBACK') AND effective_date BETWEEN ? AND ?
                """, BigDecimal.class, apartmentId, p, end);
        List<AccountBalance> accounts = jdbc.query("""
                SELECT a.id, a.name, a.type, COALESCE(SUM(e.amount), 0) AS balance
                FROM financial_accounts a LEFT JOIN cashbook_entries e ON e.apartment_id = a.apartment_id AND e.account_id = a.id
                WHERE a.apartment_id = ? GROUP BY a.id, a.name, a.type ORDER BY a.name
                """, (rs, i) -> new AccountBalance(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("type"),
                rs.getBigDecimal("balance").setScale(2)), apartmentId);
        Integer flats = jdbc.queryForObject("SELECT COUNT(*) FROM flats WHERE apartment_id = ? AND active", Integer.class, apartmentId);
        BigDecimal cash = sum(accounts, "CASH");
        BigDecimal bank = sum(accounts, "BANK");
        BigDecimal clearing = sum(accounts, "CLEARING");
        Map<String, Object> w = jdbc.queryForMap("""
                SELECT (SELECT COUNT(*) FROM bank_statement_lines WHERE apartment_id = ? AND matching_status IN ('UNMATCHED', 'SUGGESTED', 'AMBIGUOUS')) AS lines,
                       (SELECT COUNT(*) FROM settlements WHERE apartment_id = ? AND status = 'DISCREPANCY') AS settlements,
                       (SELECT COUNT(*) FROM webhook_events WHERE apartment_id = ? AND status IN ('NEEDS_REVIEW', 'DEAD')) AS events,
                       (SELECT COUNT(*) FROM payment_orders WHERE apartment_id = ? AND status = 'CREATED' AND expires_at < now()) AS orders,
                       (SELECT COUNT(*) FROM payment_reversals WHERE apartment_id = ? AND status = 'PENDING') AS refunds
                """, apartmentId, apartmentId, apartmentId, apartmentId, apartmentId);
        Map<String, Object> ex = jdbc.queryForMap("""
                SELECT (SELECT COALESCE(-SUM(amount), 0) FROM cashbook_entries WHERE apartment_id = ? AND effective_date BETWEEN ? AND ?
                          AND event_kind IN ('EXPENSE_PAYMENT', 'EXPENSE_PAYMENT_REVERSAL', 'GATEWAY_FEE')) AS paid,
                       (SELECT COALESCE(SUM(amount - paid_total), 0) FROM expenses WHERE apartment_id = ? AND status IN ('APPROVED', 'PARTIALLY_PAID')) AS unpaid,
                       (SELECT COUNT(*) FROM expenses WHERE apartment_id = ? AND status = 'SUBMITTED') AS awaiting
                """, apartmentId, p, end, apartmentId, apartmentId);
        ReconciliationWarnings warnings = new ReconciliationWarnings(((Number) w.get("lines")).longValue(),
                ((Number) w.get("settlements")).longValue(), ((Number) w.get("events")).longValue(),
                ((Number) w.get("orders")).longValue(), ((Number) w.get("refunds")).longValue());
        return new Dashboard(p, flats == null ? 0 : flats, ((Number) inv.get("n")).intValue(), dec(inv.get("billed")),
                dec(inv.get("collected")), dec(inv.get("current_out")), dec(inv.get("arrears")), dec(inv.get("total_out")),
                dec(pay.get("credit")), dec(receipts), ((Number) pay.get("pending")).longValue(), dec(pay.get("pending_amount")),
                cash, bank, clearing, accounts, warnings, dec(ex.get("paid")), dec(ex.get("unpaid")), ((Number) ex.get("awaiting")).longValue());
    }

    private static BigDecimal sum(List<AccountBalance> accounts, String type) {
        return accounts.stream().filter(a -> a.type().equals(type)).map(AccountBalance::balance)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
    }

    private static BigDecimal dec(Object o) {
        return o == null ? BigDecimal.ZERO.setScale(2) : new BigDecimal(o.toString()).setScale(2);
    }
}
