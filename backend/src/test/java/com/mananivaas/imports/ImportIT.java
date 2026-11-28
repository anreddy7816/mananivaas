package com.mananivaas.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.membership.InvitationService;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;

class ImportIT extends AbstractIntegrationTest {

    @MockitoSpyBean
    InvitationService invitationService;

    Fixtures.Society s;
    String admin;
    String base;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("IMP-A");
        admin = fixtures.login(mvc, s.admin().getEmail());
        base = "/api/v1/apartments/" + s.id() + "/imports";
    }

    static String fiftyFlatCsv() {
        StringBuilder sb = new StringBuilder("block,flat_code,area_sqft,member_name,member_email,member_mobile,relationship,billing_responsible,opening_arrears,arrears_as_of\n");
        for (int i = 1; i <= 50; i++) {
            String block = i <= 25 ? "C" : "D";
            String arrears = i <= 6 ? "2500.00" : "";
            String asOf = i <= 6 ? "2026-10-31" : "";
            sb.append(block).append(',').append(300 + i).append(",1200,Demo Member ").append(i).append(",member").append(i)
                    .append("@import.test,,OWNER,yes,").append(arrears).append(',').append(asOf).append('\n');
        }
        return sb.toString();
    }

    private JsonNode preview(String fileName, String content) throws Exception {
        String body = mvc.perform(multipart(base + "/preview")
                        .file(new MockMultipartFile("file", fileName, "text/csv", content.getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return read(body);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }

    @Test
    void fiftyFlatImportPreviewsThenCommitsAtomically() throws Exception {
        JsonNode p = preview("flats.csv", fiftyFlatCsv());
        assertThat(p.get("committable").asBoolean()).isTrue();
        assertThat(p.get("totalRows").asInt()).isEqualTo(50);
        assertThat(p.at("/summary/flatsToCreate").asInt()).isEqualTo(50);
        assertThat(p.at("/summary/blocksToCreate").asInt()).isEqualTo(2);
        assertThat(p.at("/summary/membersToInvite").asInt()).isEqualTo(50);
        assertThat(p.at("/summary/arrearsTotal").asText()).isEqualTo("15000.00"); // money is a JSON string
        // Preview creates nothing.
        assertThat(count("SELECT count(*) FROM flats WHERE apartment_id = ?")).isEqualTo(2);

        String id = p.get("importId").asText();
        mvc.perform(post(base + "/" + id + "/commit").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flatsCreated").value(50))
                .andExpect(jsonPath("$.blocksCreated").value(2))
                .andExpect(jsonPath("$.membershipsInvited").value(50))
                .andExpect(jsonPath("$.openingBalancesCreated").value(6));

        assertThat(count("SELECT count(*) FROM flats WHERE apartment_id = ?")).isEqualTo(52);
        assertThat(count("SELECT count(*) FROM memberships WHERE apartment_id = ? AND status = 'INVITED' AND role = 'RESIDENT'")).isEqualTo(50);
        assertThat(count("SELECT count(*) FROM flat_members WHERE apartment_id = ? AND billing_responsible")).isEqualTo(52);
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM flat_opening_balances WHERE apartment_id = ?",
                java.math.BigDecimal.class, s.id())).isEqualByComparingTo("15000.00");
        assertThat(mailbox.sent()).hasSize(50);

        // Committing twice, or re-importing the identical file, is refused.
        mvc.perform(post(base + "/" + id + "/commit").header("Authorization", "Bearer " + admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IMPORT_ALREADY_COMMITTED"));
        JsonNode again = preview("flats-copy.csv", fiftyFlatCsv());
        assertThat(again.get("committable").asBoolean()).isFalse();
        assertThat(again.get("fileErrors").toString()).contains("DUPLICATE_IMPORT");
    }

    @Test
    void rowErrorsBlockCommitAndProduceEscapedErrorFile() throws Exception {
        String csv = "flat_code,member_name,member_email\n"
                + "=HYPERLINK(\"http://evil.test\"),Bad,x@y.test\n"
                + "101,Dup,dup@y.test\n"   // flat 101 has no block here -> new flat; fine
                + "102,No Email,\n"
                + ",Missing,m@y.test\n";
        JsonNode p = preview("bad.csv", csv);
        assertThat(p.get("committable").asBoolean()).isFalse();
        assertThat(p.get("errorRows").asInt()).isEqualTo(3);
        String id = p.get("importId").asText();
        mvc.perform(post(base + "/" + id + "/commit").header("Authorization", "Bearer " + admin))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("IMPORT_HAS_ERRORS"));

        String errorFile = mvc.perform(get(base + "/" + id + "/errors.csv").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(errorFile).contains("row,column,code,message,value");
        assertThat(errorFile).contains("\"'=HYPERLINK(\"\"HTTP://EVIL.TEST\"\")\"");
        assertThat(errorFile).doesNotContain(",=HYPERLINK");
        assertThat(errorFile).contains("IDENTIFIER_REQUIRED").contains("REQUIRED");
    }

    @Test
    void existingFlatsAreReportedAsConflicts() throws Exception {
        JsonNode p = preview("existing.csv", "block,flat_code\nA,101\nA,105\n");
        assertThat(p.get("errors").get(0).get("code").asText()).isEqualTo("FLAT_ALREADY_EXISTS");
        assertThat(p.get("errors").get(0).get("row").asInt()).isEqualTo(2);
    }

    @Test
    void failureDuringCommitRollsBackEverything() throws Exception {
        JsonNode p = preview("flats.csv", fiftyFlatCsv());
        // Stub the target behind the transactional proxy (AopTestUtils, as Spring documents for spied AOP beans).
        InvitationService target = AopTestUtils.getUltimateTargetObject(invitationService);
        doThrow(new IllegalStateException("simulated failure")).when(target).issue(any(), any(), any(), any());
        mvc.perform(post(base + "/" + p.get("importId").asText() + "/commit").header("Authorization", "Bearer " + admin))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
        assertThat(count("SELECT count(*) FROM flats WHERE apartment_id = ?")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM blocks WHERE apartment_id = ?")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM memberships WHERE apartment_id = ?")).isEqualTo(4);
        assertThat(count("SELECT count(*) FROM flat_opening_balances WHERE apartment_id = ?")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM import_batches WHERE id = ?::uuid", String.class,
                p.get("importId").asText())).isEqualTo("PREVIEWED");
        assertThat(mailbox.sent()).isEmpty();
    }

    @Test
    void concurrentCommitsOfTheSameImportSucceedExactlyOnce() throws Exception {
        String id = preview("flats.csv", fiftyFlatCsv()).get("importId").asText();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                calls.add(() -> mvc.perform(post(base + "/" + id + "/commit").header("Authorization", "Bearer " + admin))
                        .andReturn().getResponse().getStatus());
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(calls)) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsOnlyOnce(200);
            assertThat(statuses.stream().filter(x -> x == 409).count()).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM flats WHERE apartment_id = ?")).isEqualTo(52);
    }

    @Test
    void rejectsUnsafeUploads() throws Exception {
        mvc.perform(multipart(base + "/preview")
                        .file(new MockMultipartFile("file", "payload.exe", "application/octet-stream", "MZ\u0090\u0000".getBytes(StandardCharsets.ISO_8859_1)))
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("FILE_TYPE_INVALID"));
        mvc.perform(multipart(base + "/preview")
                        .file(new MockMultipartFile("file", "fake.xlsx", "application/vnd.ms-excel", "flat_code\n1".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("FILE_TYPE_INVALID"));
    }
}
