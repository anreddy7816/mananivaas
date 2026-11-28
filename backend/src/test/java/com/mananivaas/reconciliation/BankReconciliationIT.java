package com.mananivaas.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;

/** Bank statement CSV import with explicit mapping, duplicate detection and authorized matching (spec §2). */
class BankReconciliationIT extends AbstractIntegrationTest {

    static final LocalDate CURRENT = LocalDate.now(ZoneId.of("Asia/Kolkata")).withDayOfMonth(1);
    static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    static final String MAPPING = "{\"dateColumn\":\"Txn Date\",\"dateFormat\":\"dd/MM/yyyy\",\"creditColumn\":\"Credit\","
            + "\"debitColumn\":\"Debit\",\"referenceColumn\":\"Ref No\",\"descriptionColumn\":\"Narration\"}";

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    String treasurerToken;
    UUID bank;
    String paidOn;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("REC-A");
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        treasurerToken = fixtures.login(mvc, s.treasurer().getEmail());
        treasurer = admin.as(treasurerToken);
        bank = admin.account("SB account", "BANK", "0.00");
        admin.fixedRule("2500.00", 10, "2026-01-01");
        treasurer.generate(CURRENT.toString());
        paidOn = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString();
    }

    @Test
    void importSuggestsMatchesFlagsAmbiguityAndRequiresAuthorizedConfirmation() throws Exception {
        // Two UPI payments of the same amount on the same day: only the reference can tell them apart.
        JsonNode p1 = record(s.flat1().getId(), "UPI-7781");
        JsonNode p2 = record(s.flat2().getId(), "UPI-7782");
        String d = LocalDate.parse(paidOn).format(DMY);
        String csv = "Txn Date,Narration,Ref No,Debit,Credit,Balance\n"
                + d + ",UPI/CR/UPI-7781/Resident,UPI-7781,,\"2,500.00\",2500.00\n"
                + d + ",Deposit,,,2500.00,5000.00\n"
                + d + ",Bank charges,,59.00,,4941.00\n";

        JsonNode preview = preview(csv, "stmt-nov.csv");
        assertThat(preview.get("totalRows").asInt()).isEqualTo(3);
        assertThat(preview.get("errorRows").asInt()).isZero();
        assertThat(preview.get("lines").get(2).get("amount").asText()).isEqualTo("-59.00");
        // preview writes no statement lines
        assertThat(count("SELECT count(*) FROM bank_statement_lines WHERE apartment_id = ?")).isZero();

        JsonNode commit = treasurer.ok(treasurer.post("/bank-imports/" + preview.get("importId").asText() + "/commit", null, null));
        assertThat(commit.get("inserted").asInt()).isEqualTo(3);
        assertThat(commit.get("suggested").asInt()).isEqualTo(1);   // UPI-7781 by reference
        assertThat(commit.get("ambiguous").asInt()).isEqualTo(1);   // the deposit: two candidates
        assertThat(commit.get("unmatched").asInt()).isEqualTo(1);   // bank charges: nothing in the cashbook

        JsonNode unmatched = treasurer.get("/reconciliation/unmatched?accountId=" + bank);
        JsonNode lines = unmatched.get("lines");
        assertThat(lines).hasSize(3);
        JsonNode suggested = find(lines, "SUGGESTED");
        String p1Entry = entryFor(p1);
        assertThat(suggested.get("suggestedEntryId").asText()).isEqualTo(p1Entry);

        // Confirm the suggestion; the ambiguous deposit is matched manually to the other payment.
        treasurer.ok(treasurer.post("/reconciliation/matches", Map.of("bankLineId", suggested.get("id").asText(),
                "cashbookEntryIds", List.of(p1Entry)), null));
        JsonNode ambiguous = find(lines, "AMBIGUOUS");
        // wrong amount combination is refused
        MvcResult wrong = treasurer.post("/reconciliation/matches", Map.of("bankLineId", ambiguous.get("id").asText(),
                "cashbookEntryIds", List.of(entryFor(p2), entryFor(p1))), null);
        assertThat(wrong.getResponse().getStatus()).isIn(409, 422);
        // an entry cannot be matched twice
        MvcResult twice = treasurer.post("/reconciliation/matches", Map.of("bankLineId", ambiguous.get("id").asText(),
                "cashbookEntryIds", List.of(p1Entry)), null);
        assertThat(twice.getResponse().getStatus()).isEqualTo(409);
        treasurer.ok(treasurer.post("/reconciliation/matches", Map.of("bankLineId", ambiguous.get("id").asText(),
                "cashbookEntryIds", List.of(entryFor(p2))), null));

        // bank charges: ignored with a reason (to be booked as an expense in M4)
        JsonNode charges = find(lines, "UNMATCHED");
        treasurer.ok(treasurer.post("/reconciliation/lines/" + charges.get("id").asText() + "/ignore",
                Map.of("reason", "Bank charges, expense to be recorded"), null));

        assertThat(treasurer.get("/reconciliation/unmatched?accountId=" + bank).get("lines")).isEmpty();
        assertThat(admin.get("/dashboard").get("reconciliation").get("unmatchedBankLines").asLong()).isZero();
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'RECONCILIATION_MATCHED'")).isEqualTo(2);

        // the same file again is rejected; an overlapping statement only adds the new line
        MvcResult again = previewRaw(csv, "stmt-nov.csv");
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        String overlap = csv + d + ",UPI/CR/NEW,UPI-9999,,1200.00,6141.00\n";
        JsonNode p2preview = preview(overlap, "stmt-nov-2.csv");
        assertThat(p2preview.get("duplicateRows").asInt()).isEqualTo(3);
        JsonNode c2 = treasurer.ok(treasurer.post("/bank-imports/" + p2preview.get("importId").asText() + "/commit", null, null));
        assertThat(c2.get("inserted").asInt()).isEqualTo(1);
        assertThat(c2.get("duplicates").asInt()).isEqualTo(3);
        // committing twice is refused
        assertThat(treasurer.post("/bank-imports/" + p2preview.get("importId").asText() + "/commit", null, null)
                .getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void rowErrorsBlockCommitAndMappingIsValidated() throws Exception {
        String csv = "Txn Date,Narration,Ref No,Debit,Credit\n31/02/2026,Bad date,,,100.00\n01/03/2026,No amount,,,\n";
        JsonNode preview = preview(csv, "bad.csv");
        assertThat(preview.get("errorRows").asInt()).isEqualTo(2);
        assertThat(preview.get("lines").get(0).get("errors").get(0).asText()).isEqualTo("DATE_INVALID");
        assertThat(preview.get("lines").get(1).get("errors").get(0).asText()).isEqualTo("AMOUNT_REQUIRED");
        MvcResult commit = treasurer.post("/bank-imports/" + preview.get("importId").asText() + "/commit", null, null);
        assertThat(commit.getResponse().getStatus()).isEqualTo(422);
        assertThat(count("SELECT count(*) FROM bank_statement_lines WHERE apartment_id = ?")).isZero();

        MvcResult badMapping = mvc.perform(multipart("/api/v1/apartments/" + s.id() + "/bank-imports/preview")
                .file(new MockMultipartFile("file", "x.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .param("accountId", bank.toString())
                .param("mapping", "{\"dateColumn\":\"Date\",\"dateFormat\":\"dd/MM/yyyy\",\"amountColumn\":\"Amount\"}")
                .header("Authorization", "Bearer " + treasurerToken)).andReturn();
        assertThat(badMapping.getResponse().getStatus()).isEqualTo(422);
        assertThat(badMapping.getResponse().getContentAsString()).contains("MAPPING_INVALID", "UNKNOWN_COLUMN");
    }

    @Test
    void residentsAndOtherSocietiesCannotReconcile() throws Exception {
        String residentToken = fixtures.login(mvc, s.resident1().getEmail());
        MvcResult r = mvc.perform(multipart("/api/v1/apartments/" + s.id() + "/bank-imports/preview")
                .file(new MockMultipartFile("file", "x.csv", "text/csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8)))
                .param("accountId", bank.toString()).param("mapping", MAPPING)
                .header("Authorization", "Bearer " + residentToken)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        Fixtures.Society other = fixtures.society("REC-B");
        BillingApi outsider = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, other.treasurer().getEmail()));
        assertThat(outsider.getRaw("/reconciliation/unmatched?accountId=" + bank).getResponse().getStatus()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode record(UUID flatId, String ref) throws Exception {
        return treasurer.ok(treasurer.post("/payments/manual", Map.of("flatId", flatId, "amount", "2500.00", "method", "UPI",
                "reference", ref, "paidOn", paidOn, "accountId", bank, "confirmNow", true), "pay-" + UUID.randomUUID()));
    }

    private String entryFor(JsonNode payment) {
        return jdbc.queryForObject("SELECT id FROM cashbook_entries WHERE apartment_id = ? AND source_id = ? AND event_kind = 'RECEIPT'",
                UUID.class, s.id(), UUID.fromString(payment.get("id").asText())).toString();
    }

    private JsonNode preview(String csv, String name) throws Exception {
        MvcResult r = previewRaw(csv, name);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(201);
        return read(r.getResponse().getContentAsString());
    }

    private MvcResult previewRaw(String csv, String name) throws Exception {
        return mvc.perform(multipart("/api/v1/apartments/" + s.id() + "/bank-imports/preview")
                .file(new MockMultipartFile("file", name, "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .param("accountId", bank.toString()).param("mapping", MAPPING)
                .header("Authorization", "Bearer " + treasurerToken)).andReturn();
    }

    private static JsonNode find(JsonNode lines, String status) {
        List<JsonNode> hits = new ArrayList<>();
        lines.forEach(l -> {
            if (l.get("status").asText().equals(status)) {
                hits.add(l);
            }
        });
        assertThat(hits).as(status).hasSize(1);
        return hits.get(0);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }
}
