package com.mananivaas.notices;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.notifications.NotificationJobs;
import com.mananivaas.notifications.OutboundMessage;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Notices and reminders (spec §2): localized notices, deduplicated reminders, opt-out, no public shaming, delivery log. */
class NoticesRemindersIT extends AbstractIntegrationTest {

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired
    NotificationJobs jobs;
    @Autowired
    ReminderService reminders;

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    BillingApi resident1;
    String resident2Token;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("NTC-A");
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        treasurer = admin.as(fixtures.login(mvc, s.treasurer().getEmail()));
        resident1 = admin.as(fixtures.login(mvc, s.resident1().getEmail()));
        resident2Token = fixtures.login(mvc, s.resident2().getEmail());
    }

    @Test
    void noticesAreDraftedPublishedLocalizedAndEmailedOnce() throws Exception {
        assertThat(resident1.post("/notices", Map.of("titleEn", "x", "bodyEn", "y"), null).getResponse().getStatus()).isEqualTo(403);
        assertThat(treasurer.post("/notices", Map.of("titleEn", "Water cut", "bodyEn", "No water", "titleTe", "నీటి సరఫరా నిలిపివేత"),
                null).getResponse().getContentAsString()).contains("TELUGU_INCOMPLETE");

        JsonNode n = treasurer.ok(treasurer.post("/notices", Map.of("titleEn", "Water supply off on Sunday",
                "bodyEn", "Tank cleaning from 9 am to 1 pm.", "titleTe", "ఆదివారం నీటి సరఫరా ఉండదు",
                "bodyTe", "ఉదయం 9 నుండి మధ్యాహ్నం 1 వరకు ట్యాంక్ శుభ్రత."), null));
        assertThat(n.get("status").asText()).isEqualTo("DRAFT");
        assertThat(resident1.get("/notices")).isEmpty();

        JsonNode published = treasurer.ok(treasurer.post("/notices/" + n.get("id").asText() + "/publish", Map.of("emailResidents", true), null));
        assertThat(published.get("status").asText()).isEqualTo("PUBLISHED");
        JsonNode seen = resident1.get("/notices");
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0).get("titleTe").asText()).isEqualTo("ఆదివారం నీటి సరఫరా ఉండదు");
        // publishing again is refused; each member gets exactly one email
        assertThat(treasurer.post("/notices/" + n.get("id").asText() + "/publish", Map.of("emailResidents", true), null)
                .getResponse().getContentAsString()).contains("NOTICE_NOT_EDITABLE");
        assertThat(count("SELECT count(*) FROM notification_jobs WHERE apartment_id = ? AND template_key = 'NOTICE_PUBLISHED'")).isEqualTo(4);
        jobs.dispatch();
        List<OutboundMessage> sent = mailbox.sent().stream().filter(m -> m.template() == OutboundMessage.TemplateKey.NOTICE_PUBLISHED).toList();
        assertThat(sent).hasSize(4);
        assertThat(sent).anyMatch(m -> m.toEmail().equals(s.resident1().getEmail()) && m.params().get("title").equals("Water supply off on Sunday"));

        // scheduled for later: invisible to residents until then
        JsonNode later = admin.ok(admin.post("/notices", Map.of("titleEn", "AGM next month", "bodyEn", "Details soon"), null));
        admin.ok(admin.post("/notices/" + later.get("id").asText() + "/publish",
                Map.of("publishAt", Instant.now().plus(2, ChronoUnit.DAYS).toString(), "emailResidents", false), null));
        assertThat(resident1.get("/notices")).hasSize(1);
        assertThat(admin.get("/notices?all=true")).hasSize(2);
        // archive hides it
        admin.ok(admin.post("/notices/" + n.get("id").asText() + "/archive", null, null));
        assertThat(resident1.get("/notices")).isEmpty();
    }

    @Test
    void remindersGoOnlyToTheFlatsOwnResidentAreDeduplicatedAndHonourOptOut() throws Exception {
        admin.fixedRule("2500.00", 1, "2026-01-01");
        LocalDate period = TODAY.withDayOfMonth(1).minusMonths(1); // due on the 1st of last month: overdue
        treasurer.generate(period.toString());

        assertThat(resident1.post("/reminders", null, null).getResponse().getStatus()).isEqualTo(403);
        JsonNode first = treasurer.ok(treasurer.post("/reminders", Map.of(), null));
        assertThat(first.get("queued").asInt()).isEqualTo(2);
        JsonNode again = treasurer.ok(treasurer.post("/reminders", Map.of(), null));
        assertThat(again.get("queued").asInt()).isZero();
        assertThat(again.get("alreadySentToday").asInt()).isEqualTo(2);

        // resident 2 opts out before the reminder goes out: it is skipped at send time
        MvcResult pref = mvc.perform(MockMvcRequestBuilders.patch("/api/v1/me/preferences").header("Authorization", "Bearer " + resident2Token)
                .contentType("application/json").content(toJson(Map.of("remindersOptOut", true)))).andReturn();
        assertThat(read(pref.getResponse().getContentAsString()).get("remindersOptOut").asBoolean()).isTrue();
        jobs.dispatch();
        List<OutboundMessage> sent = mailbox.sent().stream().filter(m -> m.template() == OutboundMessage.TemplateKey.DUES_REMINDER).toList();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).toEmail()).isEqualTo(s.resident1().getEmail());
        assertThat(sent.get(0).params()).containsEntry("flat", "A-101").containsEntry("amount", "₹2,500.00");
        assertThat(sent.get(0).params().values().toString()).doesNotContain("A-102", "Resident Two"); // no other flats or names
        JsonNode log = treasurer.get("/notifications");
        assertThat(log.toString()).contains("OPTED_OUT", "SENT");
        assertThat(resident1.getRaw("/notifications").getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void scheduledRemindersFollowTheSocietyOffsetsOnce() throws Exception {
        admin.fixedRule("2500.00", 1, "2026-01-01");
        LocalDate period = TODAY.withDayOfMonth(1);
        treasurer.generate(period.toString());
        long offset = ChronoUnit.DAYS.between(period, TODAY); // due on the 1st of this month
        JsonNode settings = admin.get("/settings");
        assertThat(settings.get("remindersEnabled").asBoolean()).isFalse();
        assertThat(reminders.runSchedule()).isZero(); // off by default
        MvcResult bad = patchSettings(Map.of("reminderOffsets", "3;x", "version", settings.get("version").asLong()));
        assertThat(bad.getResponse().getStatus()).isEqualTo(400);
        MvcResult ok = patchSettings(Map.of("remindersEnabled", true, "reminderOffsets", "-3," + offset,
                "version", settings.get("version").asLong()));
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(reminders.runSchedule()).isEqualTo(2);
        assertThat(reminders.runSchedule()).isZero(); // the same invoice/offset is never queued twice
        assertThat(count("SELECT count(*) FROM notification_jobs WHERE apartment_id = ? AND dedupe_key LIKE 'auto:%'")).isEqualTo(2);
    }

    private MvcResult patchSettings(Map<String, Object> body) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.patch("/api/v1/apartments/" + s.id() + "/settings")
                .header("Authorization", "Bearer " + fixtures.login(mvc, s.admin().getEmail()))
                .contentType("application/json").content(toJson(body))).andReturn();
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }
}
