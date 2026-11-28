package com.mananivaas.attachments.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.support.ExpenseApi;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;

/** Upload → ClamAV verdict → what may be downloaded (ADR-0013), against a stub clamd. */
class AttachmentScanIT extends AbstractIntegrationTest {
    static final StubClamd CLAMD;

    static {
        try {
            CLAMD = new StubClamd();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void scanner(DynamicPropertyRegistry r) {
        r.add("app.attachments.scan.mode", () -> "clamd");
        r.add("app.attachments.scan.host", () -> "127.0.0.1");
        r.add("app.attachments.scan.port", CLAMD::port);
        r.add("app.attachments.scan.timeout", () -> "PT1S");
        r.add("app.attachments.scan.max-attempts", () -> "2");
    }

    @AfterAll
    static void stop() throws Exception {
        CLAMD.close();
    }

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    AttachmentScanJobs jobs;

    Fixtures.Society s;
    String adminToken;
    String expenseId;

    @BeforeEach
    void setUp() throws Exception {
        CLAMD.mode = StubClamd.Mode.NORMAL;
        s = fixtures.society("SCAN-A");
        adminToken = fixtures.login(mvc, s.admin().getEmail());
        BillingApi admin = new BillingApi(mvc, json, s.id(), adminToken);
        String repairs = ExpenseApi.category(admin, "REPAIRS", false);
        expenseId = ExpenseApi.create(admin, repairs, null, "Plumber", LocalDate.now(ZoneId.of("Asia/Kolkata")), "500.00", "Tap", null)
                .get("id").asText();
    }

    JsonNode upload(String content) throws Exception {
        MvcResult r = mvc.perform(multipart("/api/v1/apartments/" + s.id() + "/expenses/" + expenseId + "/attachments")
                .file(new MockMultipartFile("file", "bill.pdf", "application/pdf", content.getBytes(StandardCharsets.US_ASCII)))
                .header("Authorization", "Bearer " + adminToken)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return json.readTree(r.getResponse().getContentAsString());
    }

    MvcResult download(String id) throws Exception {
        return mvc.perform(get("/api/v1/apartments/" + s.id() + "/attachments/" + id).header("Authorization", "Bearer " + adminToken))
                .andReturn();
    }

    String status(String id) {
        return jdbc.queryForObject("SELECT scan_status FROM attachments WHERE id = ?", String.class, UUID.fromString(id));
    }

    @Test
    void cleanFileIsScannedRightAfterUploadAndServed() throws Exception {
        String id = upload("%PDF-1.4 plumber bill").get("id").asText();
        assertThat(status(id)).isEqualTo("CLEAN");
        assertThat(download(id).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void infectedFileIsQuarantinedContentDeletedAndAudited() throws Exception {
        String id = upload("%PDF-1.4 " + StubClamd.MARKER).get("id").asText();
        assertThat(status(id)).isEqualTo("INFECTED");
        assertThat(jdbc.queryForObject("SELECT scan_signature FROM attachments WHERE id = ?", String.class, UUID.fromString(id)))
                .isEqualTo("Test.Malware.Marker");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_contents WHERE attachment_id = ?", Integer.class,
                UUID.fromString(id))).isZero();
        assertThat(download(id).getResponse().getContentAsString()).contains("FILE_QUARANTINED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'ATTACHMENT_QUARANTINED' AND apartment_id = ?",
                Integer.class, s.id())).isEqualTo(1);
    }

    @Test
    void scannerOutageHoldsFilesBacksOffThenFailsAndStaffCanRescan() throws Exception {
        CLAMD.mode = StubClamd.Mode.ERROR;
        String id = upload("%PDF-1.4 receipt").get("id").asText();
        assertThat(status(id)).isEqualTo("NOT_SCANNED");
        MvcResult pending = download(id);
        assertThat(pending.getResponse().getStatus()).isEqualTo(409);
        assertThat(pending.getResponse().getContentAsString()).contains("FILE_SCAN_PENDING");

        // backoff: not due yet, so the job leaves it alone
        assertThat(jobs.scanDue()).isZero();
        jdbc.update("UPDATE attachments SET next_scan_at = now() - interval '1 minute' WHERE id = ?", UUID.fromString(id));
        assertThat(jobs.scanDue()).isEqualTo(1); // second failure reaches max-attempts=2
        assertThat(status(id)).isEqualTo("SCAN_FAILED");
        assertThat(download(id).getResponse().getContentAsString()).contains("FILE_SCAN_FAILED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'ATTACHMENT_SCAN_FAILED' AND apartment_id = ?",
                Integer.class, s.id())).isEqualTo(1);

        // scanner back; staff retries
        CLAMD.mode = StubClamd.Mode.NORMAL;
        MvcResult rescan = mvc.perform(post("/api/v1/apartments/" + s.id() + "/attachments/" + id + "/rescan")
                .header("Authorization", "Bearer " + adminToken)).andReturn();
        assertThat(rescan.getResponse().getStatus()).isEqualTo(200);
        assertThat(status(id)).isEqualTo("CLEAN");
        assertThat(download(id).getResponse().getStatus()).isEqualTo(200);
        // rescan only for failed scans; a resident cannot request it
        assertThat(mvc.perform(post("/api/v1/apartments/" + s.id() + "/attachments/" + id + "/rescan")
                .header("Authorization", "Bearer " + adminToken)).andReturn().getResponse().getContentAsString()).contains("INVALID_SCAN_STATE");
        String resident = fixtures.login(mvc, s.resident1().getEmail());
        assertThat(mvc.perform(post("/api/v1/apartments/" + s.id() + "/attachments/" + id + "/rescan")
                .header("Authorization", "Bearer " + resident)).andReturn().getResponse().getStatus()).isEqualTo(403);
    }
}
