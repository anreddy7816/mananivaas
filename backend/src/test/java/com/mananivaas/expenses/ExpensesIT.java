package com.mananivaas.expenses;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.ExpenseApi;
import com.mananivaas.support.Fixtures;

/** Expense workflow, maker-checker, tanker rules, payments/corrections, attachments, water, exports (spec §2, §10). */
class ExpensesIT extends AbstractIntegrationTest {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    BillingApi resident;
    String adminToken;
    String treasurerToken;
    String residentToken;
    UUID bank;
    UUID cash;
    String water;
    String repairs;
    String supplier;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("EXP-A");
        adminToken = fixtures.login(mvc, s.admin().getEmail());
        treasurerToken = fixtures.login(mvc, s.treasurer().getEmail());
        residentToken = fixtures.login(mvc, s.resident1().getEmail());
        admin = new BillingApi(mvc, json, s.id(), adminToken);
        treasurer = admin.as(treasurerToken);
        resident = admin.as(residentToken);
        bank = admin.account("SB account", "BANK", "100000.00");
        cash = admin.account("Cash box", "CASH", "1000.00");
        water = ExpenseApi.category(admin, "WATER_TANKER", true);
        repairs = ExpenseApi.category(admin, "REPAIRS", false);
        supplier = ExpenseApi.vendor(treasurer, "Sai Water Suppliers");
    }

    @Test
    void makerCheckerAndRoles() throws Exception {
        // admin creates and submits: another admin must approve
        JsonNode own = ExpenseApi.create(admin, repairs, null, "Plumber", TODAY, "1200.00", "Tap", null);
        ExpenseApi.submit(admin, own.get("id").asText());
        assertThat(admin.post("/expenses/" + own.get("id").asText() + "/approve", null, null).getResponse().getContentAsString())
                .contains("SELF_APPROVAL_NOT_ALLOWED");
        // treasurer submits; treasurers cannot approve; admin can
        JsonNode e = ExpenseApi.create(treasurer, repairs, null, "Plumber", TODAY, "1500.00", "Pipe", null);
        ExpenseApi.submit(treasurer, e.get("id").asText());
        assertThat(treasurer.post("/expenses/" + e.get("id").asText() + "/approve", null, null).getResponse().getStatus()).isEqualTo(403);
        assertThat(ExpenseApi.approve(admin, e.get("id").asText()).get("status").asText()).isEqualTo("APPROVED");
        // residents cannot see the expense register
        assertThat(resident.getRaw("/expenses").getResponse().getStatus()).isEqualTo(403);
        // switching maker-checker off (admin setting) allows self-approval
        JsonNode settings = admin.get("/settings");
        assertThat(settings.get("expenseMakerChecker").asBoolean()).isTrue();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/apartments/" + s.id() + "/settings")
                .header("Authorization", "Bearer " + adminToken).contentType("application/json")
                .content(toJson(Map.of("expenseMakerChecker", false, "version", settings.get("version").asLong())))).andReturn();
        assertThat(ExpenseApi.approve(admin, own.get("id").asText()).get("status").asText()).isEqualTo("APPROVED");
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'EXPENSE_APPROVED'")).isEqualTo(2);
        // another society: 404
        Fixtures.Society other = fixtures.society("EXP-B");
        BillingApi outsider = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, other.admin().getEmail()));
        assertThat(outsider.getRaw("/expenses/" + e.get("id").asText()).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void onlyDraftsAreEditableAndTankerRulesApply() throws Exception {
        assertThat(ExpenseApi.createRaw(treasurer, water, supplier, null, TODAY, "2800.00", "Tanker", null).getResponse()
                .getContentAsString()).contains("TANKER_DETAILS_REQUIRED");
        assertThat(ExpenseApi.createRaw(treasurer, water, null, "Someone", TODAY, "2800.00", "Tanker", 12000).getResponse()
                .getContentAsString()).contains("TANKER_SUPPLIER_REQUIRED");
        assertThat(ExpenseApi.createRaw(treasurer, repairs, null, "Plumber", TODAY, "100.00", "Pipe", 10).getResponse()
                .getContentAsString()).contains("TANKER_NOT_ALLOWED");
        assertThat(ExpenseApi.createRaw(treasurer, repairs, null, null, TODAY, "100.00", "Pipe", null).getResponse()
                .getContentAsString()).contains("PAYEE_REQUIRED");
        assertThat(ExpenseApi.createRaw(treasurer, repairs, null, "X", TODAY.plusDays(1), "100.00", "Pipe", null).getResponse()
                .getContentAsString()).contains("DATE_IN_FUTURE");

        JsonNode t = ExpenseApi.create(treasurer, water, supplier, null, TODAY, "2800.00", "Tanker", 12000);
        assertThat(t.get("tanker").get("pricePerLitre").asText()).isEqualTo("0.2333"); // derived, ₹2,800 / 12,000 L
        assertThat(t.get("water").asBoolean()).isTrue();

        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("categoryId", water);
        edit.put("vendorId", supplier);
        edit.put("incurredDate", TODAY.toString());
        edit.put("amount", "3000.00");
        edit.put("description", "Tanker (corrected)");
        edit.put("tanker", Map.of("litres", 10000));
        edit.put("version", t.get("version").asLong());
        JsonNode edited = admin.ok(patch("/expenses/" + t.get("id").asText(), edit, treasurerToken));
        assertThat(edited.get("tanker").get("pricePerLitre").asText()).isEqualTo("0.3000");
        edit.put("version", t.get("version").asLong()); // stale
        assertThat(patch("/expenses/" + t.get("id").asText(), edit, treasurerToken).getResponse().getStatus()).isEqualTo(409);
        ExpenseApi.submit(treasurer, t.get("id").asText());
        edit.put("version", treasurer.get("/expenses/" + t.get("id").asText()).get("version").asLong());
        assertThat(patch("/expenses/" + t.get("id").asText(), edit, treasurerToken).getResponse().getContentAsString())
                .contains("EXPENSE_NOT_EDITABLE");
    }

    @Test
    void paymentsArePartialIdempotentAndCorrectedByReversal() throws Exception {
        JsonNode e = ExpenseApi.create(treasurer, repairs, null, "Lift company", TODAY, "10000.00", "Lift repair", null);
        String id = e.get("id").asText();
        assertThat(ExpenseApi.payRaw(treasurer, id, bank, "100.00", TODAY, "BANK_TRANSFER", "UTR1", null).getResponse()
                .getContentAsString()).contains("EXPENSE_NOT_APPROVED");
        ExpenseApi.submit(treasurer, id);
        ExpenseApi.approve(admin, id);

        assertThat(ExpenseApi.payRaw(treasurer, id, bank, "100.00", TODAY, "CASH", null, null).getResponse().getContentAsString())
                .contains("ACCOUNT_METHOD_MISMATCH");
        assertThat(ExpenseApi.payRaw(treasurer, id, cash, "5000.00", TODAY, "CASH", null, null).getResponse().getContentAsString())
                .contains("INSUFFICIENT_BALANCE");
        JsonNode part = treasurer.ok(ExpenseApi.payRaw(treasurer, id, bank, "4000.00", TODAY, "BANK_TRANSFER", "UTR-A", "pay-key-0001"));
        assertThat(part.get("status").asText()).isEqualTo("PARTIALLY_PAID");
        // retry with the same key: no second payment
        treasurer.ok(ExpenseApi.payRaw(treasurer, id, bank, "4000.00", TODAY, "BANK_TRANSFER", "UTR-A", "pay-key-0001"));
        assertThat(treasurer.get("/expenses/" + id).get("payments")).hasSize(1);
        assertThat(ExpenseApi.payRaw(treasurer, id, bank, "6000.01", TODAY, "BANK_TRANSFER", "UTR-B", null).getResponse()
                .getContentAsString()).contains("PAYMENT_EXCEEDS_EXPENSE");
        JsonNode full = treasurer.ok(ExpenseApi.payRaw(treasurer, id, bank, null, TODAY, "BANK_TRANSFER", "UTR-B", null));
        assertThat(full.get("status").asText()).isEqualTo("PAID");
        assertThat(balance(bank)).isEqualByComparingTo("90000.00");
        assertThat(new BigDecimal(admin.get("/dashboard").get("expensesPaidInPeriod").asText())).isEqualByComparingTo("10000.00");

        // corrections: admin reverses a payment; void is refused while money is still out
        String paymentId = full.get("payments").get(1).get("id").asText();
        assertThat(treasurer.post("/expenses/" + id + "/payments/" + paymentId + "/reverse", Map.of("reason", "x"), null)
                .getResponse().getStatus()).isEqualTo(403);
        JsonNode reversed = admin.ok(admin.post("/expenses/" + id + "/payments/" + paymentId + "/reverse",
                Map.of("reason", "Paid twice by mistake"), null));
        assertThat(reversed.get("status").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(balance(bank)).isEqualByComparingTo("96000.00");
        assertThat(admin.post("/expenses/" + id + "/void", Map.of("reason", "x"), null).getResponse().getContentAsString())
                .contains("INVALID_EXPENSE_STATE");
        assertThat(count("SELECT count(*) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'EXPENSE_PAYMENT_REVERSAL'"))
                .isEqualTo(1);
    }

    @Test
    void attachmentsAreTypeCheckedPrivateByDefaultAndSharedOnlyByAdmins() throws Exception {
        JsonNode e = ExpenseApi.create(treasurer, repairs, null, "Plumber", TODAY, "500.00", "Tap", null);
        String id = e.get("id").asText();
        byte[] pdf = "%PDF-1.4\n%fake but signed as PDF\n".getBytes(StandardCharsets.US_ASCII);
        MvcResult ok = upload(id, "bill.pdf", pdf, null, treasurerToken);
        assertThat(ok.getResponse().getStatus()).isEqualTo(201);
        JsonNode att = read(ok.getResponse().getContentAsString());
        assertThat(att.get("visibility").asText()).isEqualTo("PRIVATE");
        assertThat(att.get("mime").asText()).isEqualTo("application/pdf");
        assertThat(att.get("scanStatus").asText()).isEqualTo("NOT_SCANNED");
        // an executable renamed to .pdf is refused (type from content, not name)
        MvcResult exe = upload(id, "bill.pdf", "MZ\u0090\u0000 fake exe".getBytes(StandardCharsets.ISO_8859_1), null, treasurerToken);
        assertThat(exe.getResponse().getContentAsString()).contains("FILE_TYPE_NOT_ALLOWED");
        // only admins may share with residents
        assertThat(upload(id, "x.pdf", pdf, "RESIDENTS", treasurerToken).getResponse().getStatus()).isEqualTo(403);
        // residents cannot download private evidence, nor shared evidence of an unpublished expense
        String attId = att.get("id").asText();
        assertThat(resident.getRaw("/attachments/" + attId).getResponse().getStatus()).isEqualTo(404);
        admin.ok(patch("/attachments/" + attId, Map.of("visibility", "RESIDENTS"), adminToken));
        assertThat(resident.getRaw("/attachments/" + attId).getResponse().getStatus()).isEqualTo(404);
        MvcResult staff = treasurer.getRaw("/attachments/" + attId);
        assertThat(staff.getResponse().getStatus()).isEqualTo(200);
        assertThat(staff.getResponse().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(staff.getResponse().getContentAsByteArray()).isEqualTo(pdf);
    }

    @Test
    void waterAnalyticsCountOnlyApprovedTankersAndResidentsSeeThem() throws Exception {
        for (int i = 0; i < 3; i++) {
            ExpenseApi.paidExpense(treasurer, admin, water, supplier, null, TODAY, "2800.00", "Tanker", 12000, bank, TODAY);
        }
        JsonNode approvedUnpaid = ExpenseApi.create(treasurer, water, supplier, null, TODAY, "3000.00", "Tanker", 10000);
        ExpenseApi.submit(treasurer, approvedUnpaid.get("id").asText());
        ExpenseApi.approve(admin, approvedUnpaid.get("id").asText());
        ExpenseApi.create(treasurer, water, supplier, null, TODAY, "9999.00", "Draft tanker", 5000); // excluded
        String range = "?from=" + TODAY.withDayOfMonth(1) + "&to=" + TODAY;
        JsonNode sum = resident.get("/water/summary" + range);
        assertThat(sum.get("tankers").asLong()).isEqualTo(4);
        assertThat(sum.get("litres").asLong()).isEqualTo(46000);
        assertThat(sum.get("totalCost").asText()).isEqualTo("11400.00");
        assertThat(sum.get("pricePerLitre").asText()).isEqualTo("0.2478"); // 11,400 / 46,000 (weighted, not an average of prices)
        assertThat(resident.get("/water/deliveries" + range)).hasSize(4);
        assertThat(treasurer.get("/water/deliveries" + range)).hasSize(5); // staff also see drafts
    }

    @Test
    void exportsAreScopedAndEscapeFormulaInjection() throws Exception {
        admin.fixedRule("2500.00", 10, "2026-01-01");
        treasurer.generate(TODAY.withDayOfMonth(1).toString());
        ExpenseApi.paidExpense(treasurer, admin, repairs, null, "=HYPERLINK(\"http://evil\")", TODAY, "700.00", "+SUM(A1:A9)", null, bank, TODAY);
        String range = "?from=" + TODAY.withDayOfMonth(1) + "&to=" + TODAY;
        MvcResult csv = treasurer.getRaw("/exports/expenses" + range + "&format=csv");
        String text = csv.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv.getResponse().getContentType()).startsWith("text/csv");
        assertThat(text).contains("Report version,export-v1", "Currency,INR", "Scope,Expenses dated");
        assertThat(text).contains("\"'=HYPERLINK(\"\"http://evil\"\")\"", "\"'+SUM(A1:A9)\"");
        assertThat(text).doesNotContain(",=HYPERLINK", ",+SUM");
        MvcResult dues = treasurer.getRaw("/exports/dues?format=csv");
        assertThat(dues.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("Report,Dues", "A-101", "Total outstanding");
        try (PDDocument doc = Loader.loadPDF(treasurer.getRaw("/exports/dues?format=pdf&locale=te-IN").getResponse().getContentAsByteArray())) {
            assertThat(doc.getNumberOfPages()).isGreaterThanOrEqualTo(1);
        }
        assertThat(resident.getRaw("/exports/dues?format=csv").getResponse().getStatus()).isEqualTo(403);
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'EXPORT_CREATED'")).isEqualTo(3);
    }

    // ------------------------------------------------------------------ helpers

    private MvcResult patch(String path, Object body, String token) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/apartments/" + s.id() + path)
                .header("Authorization", "Bearer " + token).contentType("application/json").content(toJson(body))).andReturn();
    }

    private MvcResult upload(String expenseId, String name, byte[] content, String visibility, String token) throws Exception {
        var rb = multipart("/api/v1/apartments/" + s.id() + "/expenses/" + expenseId + "/attachments")
                .file(new MockMultipartFile("file", name, "application/pdf", content))
                .header("Authorization", "Bearer " + token);
        if (visibility != null) {
            rb.param("visibility", visibility);
        }
        return mvc.perform(rb).andReturn();
    }

    private BigDecimal balance(UUID accountId) throws Exception {
        for (JsonNode a : admin.get("/accounts")) {
            if (a.get("id").asText().equals(accountId.toString())) {
                return new BigDecimal(a.get("balance").asText());
            }
        }
        throw new AssertionError("account not listed");
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }
}
