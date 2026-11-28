package com.mananivaas.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;
import com.mananivaas.tenancy.Block;
import com.mananivaas.tenancy.Flat;

/**
 * M2 exit gate: a 50-flat society reconciles to hand-calculated totals (spec §3 demo figures):
 * 50 x ₹2,500 = ₹1,25,000 billed; 44 flats pay = ₹1,10,000 collected; 6 flats owe ₹15,000;
 * bank = opening ₹65,000 + ₹1,10,000 = ₹1,75,000 (expenses arrive in M4).
 */
class ReconciliationIT extends AbstractIntegrationTest {

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    final List<Flat> flats = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("REC-A");
        flats.add(s.flat1());
        flats.add(s.flat2());
        Block b = fixtures.block(s.apartment(), "B");
        for (int i = 3; i <= 50; i++) {
            flats.add(fixtures.flat(s.apartment(), b, String.valueOf(100 + i)));
        }
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        treasurer = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.treasurer().getEmail()));
    }

    private BigDecimal dec(JsonNode n, String field) {
        return new BigDecimal(n.get(field).asText());
    }

    @Test
    void fiftyFlatMonthReconcilesToHandCalculatedTotals() throws Exception {
        UUID bank = admin.account("Society SB account", "BANK", "65000.00");
        admin.fixedRule("2500.00", 10, "2026-01-01");

        JsonNode preview = treasurer.ok(treasurer.post("/invoices/preview", Map.of("period", "2026-11-01"), null));
        assertThat(preview.get("newCount").asInt()).isEqualTo(50);
        assertThat(dec(preview, "newTotal")).isEqualByComparingTo("125000.00");
        assertThat(preview.get("withoutResponsibleCount").asInt()).isEqualTo(48); // only 2 flats have occupants
        assertThat(count("SELECT count(*) FROM invoices WHERE apartment_id = ?")).isZero(); // preview writes nothing

        JsonNode gen = treasurer.generate("2026-11-01");
        assertThat(gen.get("invoicesCreated").asInt()).isEqualTo(50);
        assertThat(dec(gen, "totalAmount")).isEqualByComparingTo("125000.00");

        for (int i = 0; i < 44; i++) {
            treasurer.record(flats.get(i).getId(), "2500.00", "UPI", "UTR" + (900000 + i), bank, true);
        }

        JsonNode d = admin.get("/dashboard?period=2026-11-01");
        assertThat(d.get("invoicesInPeriod").asInt()).isEqualTo(50);
        assertThat(dec(d, "billedInPeriod")).isEqualByComparingTo("125000.00");
        assertThat(dec(d, "collectedAgainstPeriod")).isEqualByComparingTo("110000.00");
        assertThat(dec(d, "outstandingInPeriod")).isEqualByComparingTo("15000.00");
        assertThat(dec(d, "totalOutstanding")).isEqualByComparingTo("15000.00");
        assertThat(dec(d, "arrears")).isEqualByComparingTo("0.00");
        assertThat(dec(d, "receiptsInPeriod")).isEqualByComparingTo("110000.00");
        assertThat(dec(d, "bankBalance")).isEqualByComparingTo("175000.00");
        assertThat(dec(d, "advanceCredit")).isEqualByComparingTo("0.00");
        assertThat(d.get("pendingConfirmations").asLong()).isZero();

        JsonNode dues = admin.get("/dues?size=100");
        assertThat(dec(dues, "totalOutstanding")).isEqualByComparingTo("15000.00");
        assertThat(dues.get("flatsWithDues").asLong()).isEqualTo(6);
        JsonNode owing = admin.get("/dues?status=" + (java.time.LocalDate.now().isAfter(java.time.LocalDate.of(2026, 11, 10)) ? "OVERDUE" : "DUE"));
        assertThat(owing.at("/page/totalElements").asLong()).isEqualTo(6);

        // Ledger invariants: every rupee is accounted for exactly once.
        assertThat(sum("SELECT sum(amount) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'OPENING_BALANCE'")).isEqualByComparingTo("65000.00");
        assertThat(sum("SELECT sum(amount) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'RECEIPT'")).isEqualByComparingTo("110000.00");
        assertThat(sum("SELECT sum(paid_total) FROM invoices WHERE apartment_id = ?"))
                .isEqualByComparingTo(sum("SELECT sum(amount) FROM payment_allocations WHERE apartment_id = ? AND status = 'APPLIED'"));
        assertThat(sum("SELECT sum(amount) FROM payments WHERE apartment_id = ? AND status = 'CONFIRMED'"))
                .isEqualByComparingTo(sum("SELECT sum(paid_total) FROM invoices WHERE apartment_id = ?")
                        .add(sum("SELECT coalesce(sum(unallocated_amount), 0) FROM payments WHERE apartment_id = ? AND status = 'CONFIRMED'")));
        assertThat(count("SELECT count(DISTINCT number) FROM invoices WHERE apartment_id = ?")).isEqualTo(50);
    }

    @Test
    void generationIsIdempotentAndNeverDuplicates() throws Exception {
        admin.fixedRule("2500.00", 10, "2026-01-01");
        MvcResult first = treasurer.post("/invoices/generate", Map.of("period", "2026-11-01"), "monthly-run-2026-11");
        MvcResult retry = treasurer.post("/invoices/generate", Map.of("period", "2026-11-01"), "monthly-run-2026-11");
        assertThat(retry.getResponse().getStatus()).isEqualTo(201);
        assertThat(treasurer.ok(retry).get("runId")).isEqualTo(treasurer.ok(first).get("runId")); // stored response replayed
        assertThat(count("SELECT count(*) FROM invoices WHERE apartment_id = ?")).isEqualTo(50);

        JsonNode second = treasurer.generate("2026-11-01"); // new key: nothing left to bill
        assertThat(second.get("invoicesCreated").asInt()).isZero();
        assertThat(second.get("alreadyIssued").asInt()).isEqualTo(50);

        MvcResult reused = treasurer.post("/invoices/generate", Map.of("period", "2026-10-01"), "monthly-run-2026-11");
        assertThat(reused.getResponse().getStatus()).isEqualTo(409);
        assertThat(read(reused.getResponse().getContentAsString()).get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        MvcResult noKey = treasurer.post("/invoices/generate", Map.of("period", "2026-11-01"), null);
        assertThat(noKey.getResponse().getStatus()).isEqualTo(400);
        assertThat(read(noKey.getResponse().getContentAsString()).get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        assertThat(count("SELECT count(*) FROM invoices WHERE apartment_id = ?")).isEqualTo(50);
    }

    @Test
    void concurrentGenerationCreatesEachInvoiceExactlyOnce() throws Exception {
        admin.fixedRule("2500.00", 10, "2026-01-01");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<MvcResult>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String key = "concurrent-" + i + "-" + UUID.randomUUID();
                calls.add(() -> treasurer.post("/invoices/generate", Map.of("period", "2026-11-01"), key));
            }
            int created = 0;
            for (Future<MvcResult> f : pool.invokeAll(calls)) {
                created += treasurer.ok(f.get()).get("invoicesCreated").asInt();
            }
            assertThat(created).isEqualTo(50);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM invoices WHERE apartment_id = ?")).isEqualTo(50);
        assertThat(count("SELECT count(DISTINCT flat_id) FROM invoices WHERE apartment_id = ?")).isEqualTo(50);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }

    private BigDecimal sum(String sql) {
        BigDecimal v = jdbc.queryForObject(sql, BigDecimal.class, s.id());
        return v == null ? BigDecimal.ZERO : v;
    }
}
