package com.mananivaas.statements;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.ExpenseApi;
import com.mananivaas.support.Fixtures;
import com.mananivaas.tenancy.Block;

/**
 * M4 exit gate (spec §3 demo, §11): 50 flats at ₹2,500, 44 pay (₹1,10,000), six owe ₹15,000; opening
 * ₹65,000; paid expenses ₹87,500 including 10 tankers × 12,000 L × ₹2,800 = ₹28,000; closing ₹87,500.
 * Then lock → publish → reopen with versions preserved and the locked month protected.
 */
class StatementIT extends AbstractIntegrationTest {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    /** A completed month, so it can be locked. */
    static final LocalDate P = TODAY.withDayOfMonth(1).minusMonths(1);

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    BillingApi resident;
    UUID bank;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("STM-A");
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        treasurer = admin.as(fixtures.login(mvc, s.treasurer().getEmail()));
        resident = admin.as(fixtures.login(mvc, s.resident1().getEmail()));
        Block b = fixtures.block(s.apartment(), "B");
        for (int i = 1; i <= 48; i++) {
            fixtures.flat(s.apartment(), b, Integer.toString(i));
        }
        bank = UUID.fromString(admin.ok(admin.post("/accounts", Map.of("name", "Society SB", "type", "BANK",
                "openingDate", P.minusDays(1).toString(), "openingBalance", "65000.00"), null)).get("id").asText());
        admin.fixedRule("2500.00", 10, "2026-01-01");
        treasurer.generate(P.toString());
    }

    @Test
    void demoFiguresReconcileAndTheMonthEndWorkflowPreservesVersions() throws Exception {
        // 44 of 50 flats pay ₹2,500 during the month.
        JsonNode invoices = admin.get("/invoices?period=" + P + "&size=100");
        assertThat(invoices.get("totalElements").asInt()).isEqualTo(50);
        int paid = 0;
        for (JsonNode inv : invoices.get("items")) {
            if (paid == 44) {
                break;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("flatId", inv.get("flatId").asText());
            body.put("amount", "2500.00");
            body.put("method", "UPI");
            body.put("reference", "UPI-DEMO-" + paid);
            body.put("paidOn", P.plusDays(4).toString());
            body.put("accountId", bank);
            body.put("confirmNow", true);
            treasurer.ok(treasurer.post("/payments/manual", body, "demo-pay-" + paid));
            paid++;
        }

        // Expenses: 10 tankers (₹28,000) + salaries, electricity, housekeeping (₹59,500) = ₹87,500, all paid in the month.
        String water = ExpenseApi.category(admin, "WATER_TANKER", true);
        String salary = ExpenseApi.category(admin, "STAFF_SALARY", false);
        String power = ExpenseApi.category(admin, "ELECTRICITY", false);
        String cleaning = ExpenseApi.category(admin, "HOUSEKEEPING", false);
        String repairs = ExpenseApi.category(admin, "REPAIRS", false);
        String supplier = ExpenseApi.vendor(treasurer, "Sai Water Suppliers (demo)");
        for (int i = 0; i < 10; i++) {
            ExpenseApi.paidExpense(treasurer, admin, water, supplier, null, P.plusDays(i), "2800.00", "Tanker " + (i + 1), 12000, bank,
                    P.plusDays(i + 1));
        }
        ExpenseApi.paidExpense(treasurer, admin, salary, null, "Watchman and cleaner (demo)", P.plusDays(14), "30000.00", "Staff salaries",
                null, bank, P.plusDays(15));
        ExpenseApi.paidExpense(treasurer, admin, power, null, "Power utility (demo)", P.plusDays(16), "18000.00", "Common area power",
                null, bank, P.plusDays(17));
        ExpenseApi.paidExpense(treasurer, admin, cleaning, null, "Housekeeping agency (demo)", P.plusDays(18), "11500.00", "Housekeeping",
                null, bank, P.plusDays(19));
        // Approved but unpaid (disclosed, not in balances), a draft (ignored) and one awaiting approval (warning).
        JsonNode unpaid = ExpenseApi.create(treasurer, repairs, null, "Plumber (demo)", P.plusDays(20), "5000.00", "Pipe repair", null);
        ExpenseApi.submit(treasurer, unpaid.get("id").asText());
        ExpenseApi.approve(admin, unpaid.get("id").asText());
        ExpenseApi.create(treasurer, repairs, null, "Painter (demo)", P.plusDays(21), "9999.00", "Draft only", null);
        JsonNode waiting = ExpenseApi.create(treasurer, repairs, null, "Electrician (demo)", P.plusDays(22), "750.00", "Awaiting approval", null);
        ExpenseApi.submit(treasurer, waiting.get("id").asText());

        JsonNode preview = treasurer.ok(treasurer.post("/statements/preview", Map.of("period", P.toString()), null));
        JsonNode t = preview.get("totals");
        assertThat(dec(t, "opening")).isEqualByComparingTo("65000.00");
        assertThat(dec(t, "collections")).isEqualByComparingTo("110000.00");
        assertThat(dec(t, "expensesPaid")).isEqualByComparingTo("87500.00");
        assertThat(dec(t, "gatewayFees")).isEqualByComparingTo("0.00");
        assertThat(dec(t, "internalNet")).isEqualByComparingTo("0.00");
        assertThat(dec(t, "closing")).isEqualByComparingTo("87500.00");
        JsonNode acc = preview.get("accounts").get(0);
        assertThat(dec(acc, "opening")).isEqualByComparingTo("65000.00");
        assertThat(dec(acc, "inflows")).isEqualByComparingTo("110000.00");
        assertThat(dec(acc, "outflows")).isEqualByComparingTo("87500.00");
        assertThat(dec(acc, "closing")).isEqualByComparingTo("87500.00");
        BigDecimal categorySum = BigDecimal.ZERO;
        for (JsonNode c : preview.get("categories")) {
            categorySum = categorySum.add(dec(c, "amount"));
        }
        assertThat(categorySum).isEqualByComparingTo("87500.00");
        assertThat(preview.get("expenses")).hasSize(13);
        JsonNode w = preview.get("water");
        assertThat(w.get("tankers").asLong()).isEqualTo(10);
        assertThat(w.get("litres").asLong()).isEqualTo(120000);
        assertThat(dec(w, "totalCost")).isEqualByComparingTo("28000.00");
        assertThat(w.get("pricePerLitre").asText()).isEqualTo("0.2333");
        assertThat(dec(preview.get("disclosures"), "pendingDues")).isEqualByComparingTo("15000.00");
        assertThat(dec(preview.get("disclosures"), "approvedUnpaidExpenses")).isEqualByComparingTo("5000.00");
        assertThat(preview.get("warnings").toString()).contains("EXPENSES_AWAITING_APPROVAL");
        // preview writes nothing
        assertThat(count("SELECT count(*) FROM monthly_statements WHERE apartment_id = ?")).isZero();

        // Locking needs the warnings acknowledged; the current month cannot be locked.
        MvcResult unacked = treasurer.post("/statements", Map.of("period", P.toString()), null);
        assertThat(unacked.getResponse().getStatus()).isEqualTo(422);
        assertThat(unacked.getResponse().getContentAsString()).contains("STATEMENT_HAS_WARNINGS", "EXPENSES_AWAITING_APPROVAL");
        assertThat(treasurer.post("/statements", Map.of("period", TODAY.withDayOfMonth(1).toString(), "acknowledgeWarnings", true), null)
                .getResponse().getContentAsString()).contains("PERIOD_NOT_ENDED");
        JsonNode v1 = treasurer.ok(treasurer.post("/statements", Map.of("period", P.toString(), "acknowledgeWarnings", true), null));
        String v1Id = v1.get("statement").get("id").asText();
        assertThat(v1.get("statement").get("version").asInt()).isEqualTo(1);
        assertThat(v1.get("statement").get("status").asText()).isEqualTo("LOCKED");
        assertThat(dec(v1.get("statement"), "closingTotal")).isEqualByComparingTo("87500.00");

        // The locked month is protected from back-dated cash movements.
        Map<String, Object> late = new LinkedHashMap<>();
        late.put("flatId", s.flat2().getId());
        late.put("amount", "2500.00");
        late.put("method", "UPI");
        late.put("reference", "UPI-LATE-1");
        late.put("paidOn", P.plusDays(27).toString());
        late.put("accountId", bank);
        late.put("confirmNow", true);
        assertThat(treasurer.post("/payments/manual", late, "late-pay-1").getResponse().getContentAsString()).contains("PERIOD_LOCKED");
        assertThat(ExpenseApi.payRaw(treasurer, unpaid.get("id").asText(), bank, null, P.plusDays(25), "BANK_TRANSFER", "UTR-LATE", null)
                .getResponse().getContentAsString()).contains("PERIOD_LOCKED");

        // Residents see nothing until published; treasurers cannot publish.
        assertThat(resident.get("/statements")).isEmpty();
        assertThat(resident.getRaw("/statements/" + v1Id).getResponse().getStatus()).isEqualTo(404);
        assertThat(treasurer.post("/statements/" + v1Id + "/publish", null, null).getResponse().getStatus()).isEqualTo(403);
        admin.ok(admin.post("/statements/" + v1Id + "/publish", null, null));
        JsonNode seen = resident.get("/statements/" + v1Id);
        assertThat(dec(seen.get("snapshot").get("totals"), "closing")).isEqualByComparingTo("87500.00");
        assertThat(seen.get("snapshot").toString()).doesNotContain("Resident One"); // no names of residents or defaulters

        // Exports: CSV with scope/version/currency, PDF with embedded fonts, in Telugu too.
        MvcResult csv = resident.getRaw("/statements/" + v1Id + "/csv");
        String csvText = csv.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csvText).contains("Report version,statement-v1", "Currency,INR", "Summary,Opening balance,65000.00",
                "Summary,Closing balance,87500.00");
        try (PDDocument doc = Loader.loadPDF(resident.getRaw("/statements/" + v1Id + "/pdf?locale=te-IN").getResponse().getContentAsByteArray())) {
            assertThat(new PDFTextStripper().getText(doc)).contains("₹87,500.00", "₹65,000.00", "బాకీ మొత్తం");
        }

        // Reopen needs a reason and an administrator; the old version is kept; a new version can be locked.
        assertThat(treasurer.post("/statements/" + v1Id + "/reopen", Map.of("reason", "x"), null).getResponse().getStatus()).isEqualTo(403);
        assertThat(admin.post("/statements/" + v1Id + "/reopen", Map.of(), null).getResponse().getStatus()).isEqualTo(400);
        admin.ok(admin.post("/statements/" + v1Id + "/reopen", Map.of("reason", "Late plumber invoice paid in the month"), null));
        assertThat(resident.get("/statements")).isEmpty();
        // the month is open again: pay the plumber with a date in the month
        treasurer.ok(ExpenseApi.payRaw(treasurer, unpaid.get("id").asText(), bank, null, P.plusDays(25), "BANK_TRANSFER", "UTR-LATE", null));
        ExpenseApi.approve(admin, waiting.get("id").asText());
        JsonNode v2 = treasurer.ok(treasurer.post("/statements", Map.of("period", P.toString()), null)); // no warnings left
        assertThat(v2.get("statement").get("version").asInt()).isEqualTo(2);
        assertThat(dec(v2.get("snapshot").get("totals"), "closing")).isEqualByComparingTo("82500.00");
        List<JsonNode> all = new java.util.ArrayList<>();
        admin.get("/statements").forEach(all::add);
        assertThat(all).extracting(n -> n.get("version").asInt() + ":" + n.get("status").asText()).containsExactly("2:LOCKED", "1:REOPENED");
        assertThat(dec(admin.get("/statements/" + v1Id).get("snapshot").get("totals"), "closing")).isEqualByComparingTo("87500.00");
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action IN "
                + "('STATEMENT_LOCKED', 'STATEMENT_PUBLISHED', 'STATEMENT_REOPENED')")).isEqualTo(4);
    }

    private static BigDecimal dec(JsonNode n, String field) {
        return new BigDecimal(n.get(field).asText());
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }
}
