package com.mananivaas.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;

/**
 * M2 payment lifecycle, adjustments, arrears and cashbook rules (spec §2, §5), exercised through the API.
 * Periods are relative to "now" so the suite does not rot with the calendar.
 */
class PaymentsIT extends AbstractIntegrationTest {

    static final LocalDate CURRENT = LocalDate.now(ZoneId.of("Asia/Kolkata")).withDayOfMonth(1);
    static final LocalDate PREVIOUS = CURRENT.minusMonths(1);

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    BillingApi resident1;
    UUID bank;
    UUID cash;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("PAY-A");
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        treasurer = admin.as(fixtures.login(mvc, s.treasurer().getEmail()));
        resident1 = admin.as(fixtures.login(mvc, s.resident1().getEmail()));
        bank = admin.account("SB account", "BANK", "1000.00");
        cash = admin.account("Cash box", "CASH", "500.00");
        admin.fixedRule("2500.00", 10, "2026-01-01");
        treasurer.generate(PREVIOUS.toString());
        treasurer.generate(CURRENT.toString());
    }

    // ------------------------------------------------------------------ lifecycle

    @Test
    void pendingPaymentChangesNothingUntilConfirmedThenAllocatesOldestFirst() throws Exception {
        JsonNode p = treasurer.record(s.flat1().getId(), "4000.00", "UPI", "upi-ref-1", bank, false);
        assertThat(p.get("status").asText()).isEqualTo("PENDING_CONFIRMATION");
        assertThat(p.get("allocations")).hasSize(2);
        assertThat(p.get("allocations").get(0).get("status").asText()).isEqualTo("PLANNED");
        assertThat(sum("SELECT coalesce(sum(paid_total), 0) FROM invoices WHERE apartment_id = ?")).isEqualByComparingTo("0");
        assertThat(count("SELECT count(*) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'RECEIPT'")).isZero();
        assertThat(admin.get("/dashboard").get("pendingConfirmations").asLong()).isEqualTo(1);

        JsonNode confirmed = treasurer.confirm(p.get("id").asText());
        assertThat(confirmed.get("status").asText()).isEqualTo("CONFIRMED");
        JsonNode prev = invoiceFor(s.flat1().getId(), PREVIOUS);
        JsonNode cur = invoiceFor(s.flat1().getId(), CURRENT);
        assertThat(prev.get("status").asText()).isEqualTo("PAID");
        assertThat(cur.get("status").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(dec(cur, "outstanding")).isEqualByComparingTo("1000.00");
        assertThat(balance(bank)).isEqualByComparingTo("5000.00");
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'PAYMENT_CONFIRMED'")).isEqualTo(1);

        // confirming again is a no-op, not a second receipt
        treasurer.confirm(p.get("id").asText());
        assertThat(balance(bank)).isEqualByComparingTo("5000.00");
    }

    @Test
    void overpaymentBecomesAdvanceCreditThatCanBeAppliedLater() throws Exception {
        UUID flat = s.flat2().getId();
        JsonNode p = treasurer.record(flat, "5600.00", "BANK_TRANSFER", "UTR 5555", bank, true);
        assertThat(dec(p, "unallocatedAmount")).isEqualByComparingTo("600.00");
        assertThat(dec(admin.get("/dashboard"), "advanceCredit")).isEqualByComparingTo("600.00");

        treasurer.generate(CURRENT.plusMonths(1).toString());
        JsonNode applied = treasurer.ok(treasurer.post("/flats/" + flat + "/apply-credit", null, null));
        assertThat(dec(applied, "applied")).isEqualByComparingTo("600.00");
        JsonNode next = invoiceFor(flat, CURRENT.plusMonths(1));
        assertThat(dec(next, "outstanding")).isEqualByComparingTo("1900.00");
        assertThat(dec(admin.get("/dashboard"), "advanceCredit")).isEqualByComparingTo("0.00");
    }

    @Test
    void rejectedPaymentIsVoidedAndItsReferenceCanBeUsedAgain() throws Exception {
        JsonNode p = treasurer.record(s.flat1().getId(), "2500.00", "UPI", "AB-12 34", bank, false);
        MvcResult dup = treasurer.recordRaw(s.flat2().getId(), "2500.00", "UPI", "ab1234", bank, false, "k-" + UUID.randomUUID());
        assertProblem(dup, 409, "DUPLICATE_REFERENCE");

        JsonNode rejected = treasurer.ok(treasurer.post("/payments/" + p.get("id").asText() + "/reject",
                Map.of("reason", "UPI reference not found in bank statement"), null));
        assertThat(rejected.get("status").asText()).isEqualTo("REJECTED");
        assertThat(rejected.get("allocations").get(0).get("status").asText()).isEqualTo("VOIDED");
        assertThat(count("SELECT count(*) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'RECEIPT'")).isZero();

        treasurer.record(s.flat1().getId(), "2500.00", "UPI", "AB1234", bank, false);
        assertProblem(treasurer.post("/payments/" + p.get("id").asText() + "/confirm", null, null), 422, "INVALID_PAYMENT_STATE");
    }

    @Test
    void recordingIsIdempotentPerKey() throws Exception {
        MvcResult first = treasurer.recordRaw(s.flat1().getId(), "2500.00", "UPI", "IDEM-1", bank, false, "same-key");
        MvcResult retry = treasurer.recordRaw(s.flat1().getId(), "2500.00", "UPI", "IDEM-1", bank, false, "same-key");
        assertThat(treasurer.ok(retry).get("id")).isEqualTo(treasurer.ok(first).get("id"));
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isEqualTo(1);

        MvcResult changed = treasurer.recordRaw(s.flat1().getId(), "2400.00", "UPI", "IDEM-1", bank, false, "same-key");
        assertProblem(changed, 409, "IDEMPOTENCY_KEY_REUSED");
    }

    @Test
    void evidenceAccountAndDateRulesAreEnforced() throws Exception {
        assertProblem(treasurer.recordRaw(s.flat1().getId(), "100.00", "UPI", null, bank, false, k()), 400, "REFERENCE_REQUIRED");
        assertProblem(treasurer.recordRaw(s.flat1().getId(), "100.00", "CASH", null, cash, false, k()), 400, "EVIDENCE_REQUIRED");
        assertProblem(treasurer.recordRaw(s.flat1().getId(), "100.00", "CASH", "RB-1", bank, false, k()), 422, "ACCOUNT_METHOD_MISMATCH");
        assertProblem(treasurer.recordRaw(s.flat1().getId(), "100.00", "UPI", "X1", cash, false, k()), 422, "ACCOUNT_METHOD_MISMATCH");
        assertProblem(treasurer.recordRaw(s.flat1().getId(), "-1.00", "UPI", "X2", bank, false, k()), 400, null);

        Map<String, Object> future = manual(s.flat1().getId(), "100.00", "UPI", "X3", bank);
        future.put("paidOn", LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(2).toString());
        assertProblem(treasurer.post("/payments/manual", future, k()), 422, "DATE_IN_FUTURE");

        Map<String, Object> cashOk = manual(s.flat1().getId(), "100.00", "CASH", null, cash);
        cashOk.put("evidenceNote", "Receipt book 3, page 14");
        assertThat(treasurer.ok(treasurer.post("/payments/manual", cashOk, k())).get("method").asText()).isEqualTo("CASH");
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isEqualTo(1);
    }

    @Test
    void reversalRestoresDuesAndAppendsOppositeCashbookEntries() throws Exception {
        JsonNode p = treasurer.record(s.flat1().getId(), "2500.00", "CHEQUE", "CHQ-000123", bank, true);
        String id = p.get("id").asText();
        assertThat(balance(bank)).isEqualByComparingTo("3500.00");

        assertProblem(treasurer.post("/payments/" + id + "/reversals", Map.of("reason", "Cheque bounced"), null), 403, null);
        JsonNode reversed = admin.ok(admin.post("/payments/" + id + "/reversals", Map.of("reason", "Cheque bounced"), null));
        assertThat(reversed.get("status").asText()).isEqualTo("REVERSED");
        assertThat(invoiceFor(s.flat1().getId(), PREVIOUS).get("status").asText()).isEqualTo("ISSUED");
        assertThat(balance(bank)).isEqualByComparingTo("1000.00");
        assertThat(count("SELECT count(*) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'RECEIPT_REVERSAL' AND reversal_of IS NOT NULL"))
                .isEqualTo(1);
        assertProblem(admin.post("/payments/" + id + "/reversals", Map.of("reason", "again"), null), 422, "INVALID_PAYMENT_STATE");
    }

    @Test
    void cashbookIsAppendOnlyAtTheDatabase() {
        // Two layers: the runtime role has no UPDATE/DELETE privilege (ADR-0015) ...
        assertThatThrownBy(() -> jdbc.update("UPDATE cashbook_entries SET amount = 0 WHERE apartment_id = ?", s.id()))
                .rootCause().hasMessageContaining("permission denied");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM cashbook_entries WHERE apartment_id = ?", s.id()))
                .rootCause().hasMessageContaining("permission denied");
        // ... and even the owner is stopped by the append-only trigger.
        assertThatThrownBy(() -> admin().update("UPDATE cashbook_entries SET amount = 0 WHERE apartment_id = ?", s.id()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> admin().update("DELETE FROM cashbook_entries WHERE apartment_id = ?", s.id()))
                .hasMessageContaining("append-only");
    }

    @Test
    void makerCheckerBlocksSelfConfirmationWhenEnabled() throws Exception {
        jdbc.update("UPDATE apartments SET payment_maker_checker = true WHERE id = ?", s.id());
        assertProblem(treasurer.recordRaw(s.flat1().getId(), "2500.00", "UPI", "MC-1", bank, true, k()), 422,
                "SELF_CONFIRMATION_NOT_ALLOWED");
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isZero(); // whole request rolled back

        JsonNode p = treasurer.record(s.flat1().getId(), "2500.00", "UPI", "MC-2", bank, false);
        assertProblem(treasurer.post("/payments/" + p.get("id").asText() + "/confirm", null, null), 422, "SELF_CONFIRMATION_NOT_ALLOWED");
        assertThat(admin.confirm(p.get("id").asText()).get("status").asText()).isEqualTo("CONFIRMED");
    }

    // ------------------------------------------------------------------ adjustments, arrears, transfers

    @Test
    void adjustmentsNeedAdminAndCannotOverCredit() throws Exception {
        String inv = invoiceFor(s.flat1().getId(), CURRENT).get("id").asText();
        assertProblem(treasurer.post("/invoices/" + inv + "/adjustments", Map.of("amount", "-500.00", "reason", "Waiver"), k()), 403, null);

        JsonNode d = admin.ok(admin.post("/invoices/" + inv + "/adjustments",
                Map.of("amount", "-500.00", "reason", "Committee waiver for lift outage"), k()));
        assertThat(dec(d.get("invoice"), "outstanding")).isEqualByComparingTo("2000.00");
        assertThat(dec(d.get("invoice"), "total")).isEqualByComparingTo("2500.00"); // original never changes
        assertThat(d.get("adjustments")).hasSize(1);

        assertProblem(admin.post("/invoices/" + inv + "/adjustments", Map.of("amount", "-2000.01", "reason", "too much"), k()),
                422, "ADJUSTMENT_EXCEEDS_OUTSTANDING");
        assertProblem(admin.post("/invoices/" + inv + "/adjustments", Map.of("amount", "0", "reason", "nothing"), k()), 400, "AMOUNT_ZERO");
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'INVOICE_CREDITED'")).isEqualTo(1);
    }

    @Test
    void openingArrearsBecomeSeparateArrearsInvoicesExactlyOnce() throws Exception {
        jdbc.update("""
                INSERT INTO flat_opening_balances (id, apartment_id, flat_id, amount, as_of_date, source)
                VALUES (?, ?, ?, 3000.00, DATE '2026-03-31', 'MANUAL')""", UUID.randomUUID(), s.id(), s.flat1().getId());

        JsonNode first = admin.ok(admin.post("/invoices/arrears", null, null));
        assertThat(first.get("invoicesCreated").asInt()).isEqualTo(1);
        assertThat(dec(first, "totalAmount")).isEqualByComparingTo("3000.00");
        JsonNode again = admin.ok(admin.post("/invoices/arrears", null, null));
        assertThat(again.get("invoicesCreated").asInt()).isZero();

        JsonNode arrears = admin.get("/invoices?type=ARREARS");
        assertThat(arrears.get("totalElements").asLong()).isEqualTo(1);
        assertThat(arrears.at("/items/0/period").asText()).isEqualTo("2026-03-01");
        assertThat(count("SELECT count(*) FROM invoices WHERE apartment_id = ? AND type = 'MAINTENANCE'")).isEqualTo(4); // untouched

        // a payment pays the oldest debt (the arrears) first
        treasurer.record(s.flat1().getId(), "3000.00", "UPI", "ARR-1", bank, true);
        assertThat(admin.get("/invoices?type=ARREARS").at("/items/0/status").asText()).isEqualTo("PAID");
    }

    @Test
    void transfersMoveMoneyBetweenAccountsWithoutCreatingIncome() throws Exception {
        JsonNode t = treasurer.ok(treasurer.post("/accounts/transfers", Map.of("fromAccountId", cash, "toAccountId", bank,
                "amount", "400.00", "transferDate", LocalDate.now(ZoneId.of("Asia/Kolkata")).toString(), "reference", "Deposit slip 7"), null));
        assertThat(t.get("number").asText()).isNotBlank();
        assertThat(balance(cash)).isEqualByComparingTo("100.00");
        assertThat(balance(bank)).isEqualByComparingTo("1400.00");
        assertThat(dec(admin.get("/dashboard"), "receiptsInPeriod")).isEqualByComparingTo("0.00");

        assertProblem(treasurer.post("/accounts/transfers", Map.of("fromAccountId", cash, "toAccountId", bank, "amount", "100.01",
                "transferDate", "2026-01-02"), null), 422, "INSUFFICIENT_BALANCE");
        assertProblem(treasurer.post("/accounts/transfers", Map.of("fromAccountId", cash, "toAccountId", cash, "amount", "1.00",
                "transferDate", "2026-01-02"), null), 422, "SAME_ACCOUNT");
        assertProblem(treasurer.post("/accounts", Map.of("name", "Another", "type", "BANK", "openingDate", "2026-01-01",
                "openingBalance", "0.00"), null), 403, null);

        JsonNode entries = admin.get("/accounts/" + cash + "/entries");
        assertThat(entries.get("totalElements").asLong()).isEqualTo(2); // opening + transfer out
    }

    // ------------------------------------------------------------------ scoping

    @Test
    void residentSeesOnlyOwnFlatsBillsAndCannotRecordOrManage() throws Exception {
        treasurer.record(s.flat2().getId(), "2500.00", "UPI", "R2-PAY", bank, true);
        treasurer.record(s.flat1().getId(), "2500.00", "UPI", "R1-PAY", bank, true);

        JsonNode own = resident1.get("/invoices");
        assertThat(own.get("totalElements").asLong()).isEqualTo(2);
        own.get("items").forEach(i -> assertThat(i.get("flatId").asText()).isEqualTo(s.flat1().getId().toString()));
        assertThat(resident1.get("/invoices?flatId=" + s.flat2().getId()).get("totalElements").asLong()).isZero();
        String foreignInvoice = invoiceFor(s.flat2().getId(), CURRENT).get("id").asText();
        assertProblem(resident1.getRaw("/invoices/" + foreignInvoice), 404, "INVOICE_NOT_FOUND");

        JsonNode payments = resident1.get("/payments");
        assertThat(payments.get("totalElements").asLong()).isEqualTo(1);
        String foreignPayment = admin.get("/payments?flatId=" + s.flat2().getId()).at("/items/0/id").asText();
        assertProblem(resident1.getRaw("/payments/" + foreignPayment), 404, "PAYMENT_NOT_FOUND");

        JsonNode dues = resident1.get("/dues");
        assertThat(dues.at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(dues.at("/page/items/0/flatId").asText()).isEqualTo(s.flat1().getId().toString());

        assertProblem(resident1.recordRaw(s.flat1().getId(), "1.00", "UPI", "SELF", bank, false, k()), 403, null);
        assertProblem(resident1.getRaw("/dashboard"), 403, null);
        assertProblem(resident1.getRaw("/accounts"), 403, null);
        assertProblem(resident1.getRaw("/billing-rules"), 403, null);
        assertProblem(resident1.post("/invoices/generate", Map.of("period", CURRENT.toString()), k()), 403, null);
    }

    @Test
    void anotherSocietysAdminGets404OnEveryBillingRoute() throws Exception {
        Fixtures.Society b = fixtures.society("PAY-B");
        BillingApi intruder = admin.as(fixtures.login(mvc, b.admin().getEmail()));
        String inv = invoiceFor(s.flat1().getId(), CURRENT).get("id").asText();
        String pay = treasurer.record(s.flat1().getId(), "100.00", "UPI", "ISO-1", bank, false).get("id").asText();

        for (String path : new String[] {"/invoices", "/invoices/" + inv, "/payments", "/payments/" + pay, "/dues", "/dashboard",
                "/accounts", "/accounts/" + bank + "/entries", "/billing-rules"}) {
            assertThat(intruder.getRaw(path).getResponse().getStatus()).as("GET " + path).isEqualTo(404);
        }
        assertThat(intruder.post("/payments/" + pay + "/confirm", null, null).getResponse().getStatus()).isEqualTo(404);
        assertThat(intruder.post("/invoices/generate", Map.of("period", CURRENT.toString()), k()).getResponse().getStatus()).isEqualTo(404);
        assertThat(intruder.recordRaw(s.flat1().getId(), "1.00", "UPI", "ISO-2", bank, true, k()).getResponse().getStatus()).isEqualTo(404);

        // B's own routes cannot reach A's objects by id either
        BillingApi bAdmin = new BillingApi(mvc, json, b.id(), fixtures.login(mvc, b.admin().getEmail()));
        assertProblem(bAdmin.getRaw("/invoices/" + inv), 404, "INVOICE_NOT_FOUND");
        assertProblem(bAdmin.getRaw("/payments/" + pay), 404, "PAYMENT_NOT_FOUND");
        assertProblem(bAdmin.post("/payments/" + pay + "/confirm", null, null), 404, "PAYMENT_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id = ?", String.class, UUID.fromString(pay)))
                .isEqualTo("PENDING_CONFIRMATION");
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode invoiceFor(UUID flatId, LocalDate period) throws Exception {
        JsonNode page = admin.get("/invoices?type=MAINTENANCE&flatId=" + flatId + "&period=" + period);
        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        return page.get("items").get(0);
    }

    private BigDecimal balance(UUID accountId) throws Exception {
        for (JsonNode a : admin.get("/accounts")) {
            if (a.get("id").asText().equals(accountId.toString())) {
                return dec(a, "balance");
            }
        }
        throw new AssertionError("account not listed");
    }

    private Map<String, Object> manual(UUID flatId, String amount, String method, String reference, UUID accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("flatId", flatId);
        body.put("amount", amount);
        body.put("method", method);
        body.put("reference", reference);
        body.put("paidOn", LocalDate.now(ZoneId.of("Asia/Kolkata")).toString());
        body.put("accountId", accountId);
        return body;
    }

    private void assertProblem(MvcResult r, int status, String code) throws Exception {
        String body = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(body).isEqualTo(status);
        if (code != null) {
            assertThat(read(body).get("code").asText()).isEqualTo(code);
        }
    }

    private static String k() {
        return "k-" + UUID.randomUUID();
    }

    private static BigDecimal dec(JsonNode n, String field) {
        return new BigDecimal(n.get(field).asText());
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }

    private BigDecimal sum(String sql) {
        BigDecimal v = jdbc.queryForObject(sql, BigDecimal.class, s.id());
        return v == null ? BigDecimal.ZERO : v;
    }
}
