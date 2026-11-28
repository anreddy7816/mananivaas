package com.mananivaas.statements;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.mananivaas.billing.BillingPeriods;
import com.mananivaas.expenses.WaterService;

/**
 * Month-end cash statement (spec §2 "Month end", §5). Everything comes from the append-only cashbook:
 * <ul>
 *   <li>per account: opening + inflows − outflows = closing (opening balances are a baseline, never income);</li>
 *   <li>consolidated: collections (receipts net of refunds/chargebacks) − expenses paid − gateway fees;
 *       internal movements (transfers, clearing → bank settlements) are excluded and must net to zero;</li>
 *   <li>pending dues and approved-but-unpaid expenses are disclosed separately, as at preparation time;</li>
 *   <li>expense lines and category totals are cash-basis (payments dated in the month), so they add up
 *       exactly to "expenses paid".</li>
 * </ul>
 * Not a statutory balance sheet (spec §2).
 */
@Component
public class StatementCalculator {
    public static final String REPORT_VERSION = "statement-v1";

    public record AccountLine(UUID id, String name, String type, BigDecimal opening, BigDecimal inflows, BigDecimal outflows,
                              BigDecimal closing) {
    }

    public record Totals(BigDecimal opening, BigDecimal collections, BigDecimal expensesPaid, BigDecimal gatewayFees,
                         BigDecimal internalNet, BigDecimal closing) {
    }

    public record CategoryLine(String code, String labelEn, String labelTe, BigDecimal amount) {
    }

    /** {@code id} is text so published snapshots can be searched with jsonb containment. */
    public record ExpenseLine(String id, String number, LocalDate incurredDate, String categoryCode, String labelEn, String labelTe,
                              String payee, String description, BigDecimal amount, BigDecimal paidInPeriod, Integer litres) {
    }

    public record Disclosures(Instant asAt, BigDecimal pendingDues, BigDecimal approvedUnpaidExpenses) {
    }

    public record Reconciliation(long unmatchedBankLines, long settlementDiscrepancies, long paymentEventsNeedingReview,
                                 long pendingPaymentConfirmations, long expensesAwaitingApproval) {
    }

    public record Snapshot(String reportVersion, LocalDate period, LocalDate periodEnd, Instant generatedAt, String currency,
                           String societyName, List<AccountLine> accounts, Totals totals, List<CategoryLine> categories,
                           List<ExpenseLine> expenses, WaterService.Summary water, Disclosures disclosures,
                           Reconciliation reconciliation, List<String> warnings) {
    }

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final JdbcTemplate jdbc;
    private final WaterService water;
    private final Clock clock;

    public StatementCalculator(JdbcTemplate jdbc, WaterService water, Clock clock) {
        this.jdbc = jdbc;
        this.water = water;
        this.clock = clock;
    }

    public Snapshot compute(UUID apartmentId, LocalDate period) {
        LocalDate start = BillingPeriods.requirePeriodStart(period);
        LocalDate end = BillingPeriods.periodEnd(start);
        String society = jdbc.queryForObject("SELECT name FROM apartments WHERE id = ?", String.class, apartmentId);

        List<AccountLine> accounts = jdbc.query("""
                SELECT a.id, a.name, a.type,
                  COALESCE(SUM(e.amount) FILTER (WHERE e.effective_date < ? OR (e.event_kind = 'OPENING_BALANCE' AND e.effective_date <= ?)), 0) AS opening,
                  COALESCE(SUM(e.amount) FILTER (WHERE e.event_kind <> 'OPENING_BALANCE' AND e.effective_date BETWEEN ? AND ? AND e.amount > 0), 0) AS inflows,
                  COALESCE(-SUM(e.amount) FILTER (WHERE e.event_kind <> 'OPENING_BALANCE' AND e.effective_date BETWEEN ? AND ? AND e.amount < 0), 0) AS outflows,
                  COALESCE(SUM(e.amount) FILTER (WHERE e.effective_date <= ?), 0) AS closing
                FROM financial_accounts a
                LEFT JOIN cashbook_entries e ON e.apartment_id = a.apartment_id AND e.account_id = a.id
                WHERE a.apartment_id = ? AND a.opening_date <= ?
                GROUP BY a.id, a.name, a.type ORDER BY a.type, a.name
                """, (rs, i) -> new AccountLine(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("type"),
                money(rs.getBigDecimal("opening")), money(rs.getBigDecimal("inflows")), money(rs.getBigDecimal("outflows")),
                money(rs.getBigDecimal("closing"))), start, end, start, end, start, end, end, apartmentId, end);

        List<String> warnings = new ArrayList<>();
        for (AccountLine a : accounts) {
            if (a.opening().add(a.inflows()).subtract(a.outflows()).compareTo(a.closing()) != 0) {
                warnings.add("ACCOUNT_DOES_NOT_BALANCE:" + a.name()); // cannot happen with an append-only ledger; checked anyway
            }
        }

        Map<String, Object> k = jdbc.queryForMap("""
                SELECT
                  COALESCE(SUM(amount) FILTER (WHERE event_kind IN ('RECEIPT', 'RECEIPT_REVERSAL', 'REFUND', 'CHARGEBACK')), 0) AS collections,
                  COALESCE(-SUM(amount) FILTER (WHERE event_kind IN ('EXPENSE_PAYMENT', 'EXPENSE_PAYMENT_REVERSAL')), 0) AS expenses,
                  COALESCE(-SUM(amount) FILTER (WHERE event_kind = 'GATEWAY_FEE'), 0) AS fees,
                  COALESCE(SUM(amount) FILTER (WHERE event_kind IN ('TRANSFER_OUT', 'TRANSFER_IN', 'SETTLEMENT_OUT', 'SETTLEMENT_IN')), 0) AS internal
                FROM cashbook_entries WHERE apartment_id = ? AND effective_date BETWEEN ? AND ? AND event_kind <> 'OPENING_BALANCE'
                """, apartmentId, start, end);
        BigDecimal opening = accounts.stream().map(AccountLine::opening).reduce(ZERO, BigDecimal::add);
        BigDecimal closing = accounts.stream().map(AccountLine::closing).reduce(ZERO, BigDecimal::add);
        Totals totals = new Totals(opening, money(k.get("collections")), money(k.get("expenses")), money(k.get("fees")),
                money(k.get("internal")), closing);
        if (totals.internalNet().signum() != 0) {
            warnings.add("INTERNAL_MOVEMENTS_DO_NOT_NET_TO_ZERO");
        }
        if (opening.add(totals.collections()).subtract(totals.expensesPaid()).subtract(totals.gatewayFees()).add(totals.internalNet())
                .compareTo(closing) != 0) {
            warnings.add("CONSOLIDATED_TOTALS_DO_NOT_BALANCE");
        }

        List<CategoryLine> categories = jdbc.query("""
                SELECT c.code, c.label_en, c.label_te, -SUM(e.amount) AS amount
                FROM cashbook_entries e
                JOIN expense_payments p ON p.apartment_id = e.apartment_id AND p.id = e.source_id
                JOIN expenses x ON x.apartment_id = p.apartment_id AND x.id = p.expense_id
                JOIN expense_categories c ON c.apartment_id = x.apartment_id AND c.id = x.category_id
                WHERE e.apartment_id = ? AND e.source_type = 'EXPENSE_PAYMENT' AND e.effective_date BETWEEN ? AND ?
                GROUP BY c.code, c.label_en, c.label_te HAVING SUM(e.amount) <> 0 ORDER BY c.code
                """, (rs, i) -> new CategoryLine(rs.getString("code"), rs.getString("label_en"), rs.getString("label_te"),
                money(rs.getBigDecimal("amount"))), apartmentId, start, end);

        List<ExpenseLine> expenses = jdbc.query("""
                SELECT x.id, x.number, x.incurred_date, c.code, c.label_en, c.label_te, COALESCE(v.name, x.payee_name) AS payee,
                       x.description, x.amount, -SUM(e.amount) AS paid, t.litres
                FROM cashbook_entries e
                JOIN expense_payments p ON p.apartment_id = e.apartment_id AND p.id = e.source_id
                JOIN expenses x ON x.apartment_id = p.apartment_id AND x.id = p.expense_id
                JOIN expense_categories c ON c.apartment_id = x.apartment_id AND c.id = x.category_id
                LEFT JOIN vendors v ON v.apartment_id = x.apartment_id AND v.id = x.vendor_id
                LEFT JOIN tanker_deliveries t ON t.apartment_id = x.apartment_id AND t.expense_id = x.id
                WHERE e.apartment_id = ? AND e.source_type = 'EXPENSE_PAYMENT' AND e.effective_date BETWEEN ? AND ?
                GROUP BY x.id, x.number, x.incurred_date, c.code, c.label_en, c.label_te, v.name, x.payee_name, x.description, x.amount, t.litres
                HAVING SUM(e.amount) <> 0
                ORDER BY x.incurred_date, x.number
                """, (rs, i) -> new ExpenseLine(rs.getObject("id", UUID.class).toString(), rs.getString("number"),
                rs.getDate("incurred_date").toLocalDate(), rs.getString("code"), rs.getString("label_en"), rs.getString("label_te"),
                rs.getString("payee"), rs.getString("description"), money(rs.getBigDecimal("amount")), money(rs.getBigDecimal("paid")),
                rs.getObject("litres") == null ? null : rs.getInt("litres")), apartmentId, start, end);

        Map<String, Object> d = jdbc.queryForMap("""
                SELECT (SELECT COALESCE(SUM(total + adjustments_total - paid_total), 0) FROM invoices
                        WHERE apartment_id = ? AND period <= ?) AS dues,
                       (SELECT COALESCE(SUM(amount - paid_total), 0) FROM expenses
                        WHERE apartment_id = ? AND status IN ('APPROVED', 'PARTIALLY_PAID') AND incurred_date <= ?) AS unpaid
                """, apartmentId, start, apartmentId, end);
        Disclosures disclosures = new Disclosures(clock.instant(), money(d.get("dues")), money(d.get("unpaid")));

        Map<String, Object> r = jdbc.queryForMap("""
                SELECT (SELECT COUNT(*) FROM bank_statement_lines WHERE apartment_id = ? AND txn_date BETWEEN ? AND ?
                          AND matching_status IN ('UNMATCHED', 'SUGGESTED', 'AMBIGUOUS')) AS lines,
                       (SELECT COUNT(*) FROM settlements WHERE apartment_id = ? AND status = 'DISCREPANCY') AS settlements,
                       (SELECT COUNT(*) FROM webhook_events WHERE apartment_id = ? AND status IN ('NEEDS_REVIEW', 'DEAD')) AS events,
                       (SELECT COUNT(*) FROM payments WHERE apartment_id = ? AND status = 'PENDING_CONFIRMATION' AND paid_on <= ?) AS pending,
                       (SELECT COUNT(*) FROM expenses WHERE apartment_id = ? AND status = 'SUBMITTED' AND incurred_date <= ?) AS awaiting
                """, apartmentId, start, end, apartmentId, apartmentId, apartmentId, end, apartmentId, end);
        Reconciliation rec = new Reconciliation(n(r.get("lines")), n(r.get("settlements")), n(r.get("events")), n(r.get("pending")),
                n(r.get("awaiting")));
        if (rec.unmatchedBankLines() > 0) {
            warnings.add("UNRECONCILED_BANK_LINES");
        }
        if (rec.settlementDiscrepancies() > 0) {
            warnings.add("SETTLEMENT_DISCREPANCIES");
        }
        if (rec.paymentEventsNeedingReview() > 0) {
            warnings.add("PAYMENT_EVENTS_NEED_REVIEW");
        }
        if (rec.pendingPaymentConfirmations() > 0) {
            warnings.add("PAYMENTS_AWAITING_CONFIRMATION");
        }
        if (rec.expensesAwaitingApproval() > 0) {
            warnings.add("EXPENSES_AWAITING_APPROVAL");
        }

        return new Snapshot(REPORT_VERSION, start, end, clock.instant(), "INR", society, accounts, totals, categories, expenses,
                water.summaryUnchecked(apartmentId, start, end), disclosures, rec, List.copyOf(warnings));
    }

    private static BigDecimal money(Object o) {
        return o == null ? ZERO : new BigDecimal(o.toString()).setScale(2);
    }

    private static long n(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
