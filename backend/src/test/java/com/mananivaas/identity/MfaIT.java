package com.mananivaas.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;

/** Admin MFA end to end with enforcement on (ADR-0012). */
@TestPropertySource(properties = "app.mfa.enforced=true")
class MfaIT extends AbstractIntegrationTest {

    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    Clock clock;

    JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    String code(String secret, long offsetSteps) {
        return Totp.code(Totp.decodeBase32(secret), Totp.step(clock.instant().getEpochSecond()) + offsetSteps, 6);
    }

    MvcResult postJson(String url, String token, Object payload) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(req).andReturn();
    }

    JsonNode login(String email) throws Exception {
        MvcResult r = postJson("/api/v1/auth/login", null, Map.of("identifier", email, "password", Fixtures.PASSWORD));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return body(r);
    }

    /** Enrols the user and returns {secret, accessToken, recoveryCodes}. */
    record Enrolment(String secret, String accessToken, List<String> recoveryCodes) {
    }

    Enrolment enrol(String token) throws Exception {
        MvcResult setup = postJson("/api/v1/me/mfa/setup", token, Map.of("password", Fixtures.PASSWORD));
        assertThat(setup.getResponse().getStatus()).isEqualTo(200);
        String secret = body(setup).get("secret").asText();
        assertThat(body(setup).get("otpauthUri").asText()).startsWith("otpauth://totp/").contains("secret=" + secret);
        MvcResult en = postJson("/api/v1/me/mfa/enable", token, Map.of("code", code(secret, 0)));
        assertThat(en.getResponse().getStatus()).isEqualTo(200);
        assertThat(en.getResponse().getHeader("Set-Cookie")).contains("ma_refresh=");
        List<String> codes = json.convertValue(body(en).get("recoveryCodes"), json.getTypeFactory().constructCollectionType(List.class, String.class));
        return new Enrolment(secret, body(en).get("accessToken").asText(), codes);
    }

    @Test
    void adminMustEnrolThenSignsInWithACode() throws Exception {
        Fixtures.Society s = fixtures.society("MFA-A");
        String url = "/api/v1/apartments/" + s.id() + "/flats";

        // Password-only session: admin routes refused with a clear code; /me tells the UI what to do.
        String plain = login(s.admin().getEmail()).get("accessToken").asText();
        mvc.perform(get(url).header("Authorization", "Bearer " + plain)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MFA_REQUIRED"));
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + plain)).andExpect(status().isOk())
                .andExpect(jsonPath("$.mfa.required").value(true)).andExpect(jsonPath("$.mfa.satisfied").value(false))
                .andExpect(jsonPath("$.mfa.enabled").value(false));

        // Residents are unaffected.
        String resident = fixtures.login(mvc, s.resident1().getEmail());
        mvc.perform(get("/api/v1/apartments/" + s.id() + "/invoices").header("Authorization", "Bearer " + resident))
                .andExpect(status().isOk());

        // Wrong password at setup; then enrol.
        assertThat(postJson("/api/v1/me/mfa/setup", plain, Map.of("password", "wrong-password-1")).getResponse().getStatus()).isEqualTo(422);
        Enrolment e = enrol(plain);
        assertThat(e.recoveryCodes()).hasSize(10).allMatch(c -> c.matches("^[A-Z2-9]{5}-[A-Z2-9]{5}$"));
        mvc.perform(get(url).header("Authorization", "Bearer " + e.accessToken())).andExpect(status().isOk());
        // secret is stored encrypted, never in clear
        String stored = jdbc.queryForObject("SELECT mfa_secret_enc FROM users WHERE id = ?", String.class, s.admin().getId());
        assertThat(stored).doesNotContain(e.secret());

        // Next login: password gives only a challenge, no tokens or cookie.
        MvcResult first = postJson("/api/v1/auth/login", null, Map.of("identifier", s.admin().getEmail(), "password", Fixtures.PASSWORD));
        assertThat(body(first).get("mfaRequired").asBoolean()).isTrue();
        assertThat(body(first).has("accessToken")).isFalse();
        assertThat(first.getResponse().getHeader("Set-Cookie")).isNull();
        String challenge = body(first).get("mfaToken").asText();

        // The code used at enrolment cannot be replayed; a wrong code is refused; the next step's code works.
        assertThat(postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", challenge, "code", code(e.secret(), 0)))
                .getResponse().getStatus()).isEqualTo(401);
        MvcResult ok = postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", challenge, "code", code(e.secret(), 1)));
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        String verified = body(ok).get("accessToken").asText();
        mvc.perform(get(url).header("Authorization", "Bearer " + verified)).andExpect(status().isOk());
        // Challenge is single use.
        assertThat(postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", challenge, "code", code(e.secret(), 1)))
                .getResponse().getStatus()).isEqualTo(401);

        // Refresh keeps the verified state.
        String cookie = ok.getResponse().getHeader("Set-Cookie").split(";")[0];
        MvcResult refreshed = mvc.perform(post("/api/v1/auth/refresh").cookie(new jakarta.servlet.http.Cookie("ma_refresh", cookie.substring(cookie.indexOf('=') + 1))).header("X-Requested-With", "myapartment"))
                .andReturn();
        assertThat(refreshed.getResponse().getStatus()).isEqualTo(200);
        mvc.perform(get(url).header("Authorization", "Bearer " + body(refreshed).get("accessToken").asText())).andExpect(status().isOk());

        // An admin cannot switch MFA off while the role requires it.
        assertThat(postJson("/api/v1/me/mfa/disable", verified, Map.of("password", Fixtures.PASSWORD, "code", code(e.secret(), 2)))
                .getResponse().getStatus()).isEqualTo(422);

        Integer audits = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'MFA_ENABLED' AND entity_id = ?",
                Integer.class, s.admin().getId());
        assertThat(audits).isEqualTo(1);
    }

    @Test
    void recoveryCodesAreOneTimeAndChallengesBurnAfterFiveFailures() throws Exception {
        Fixtures.Society s = fixtures.society("MFA-B");
        Enrolment e = enrol(login(s.treasurer().getEmail()).get("accessToken").asText());

        String ch = login(s.treasurer().getEmail()).get("mfaToken").asText();
        String rc = e.recoveryCodes().get(0).toLowerCase().replace("-", " ");
        assertThat(postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", ch, "recoveryCode", rc)).getResponse().getStatus())
                .isEqualTo(200);
        String ch2 = login(s.treasurer().getEmail()).get("mfaToken").asText();
        assertThat(postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", ch2, "recoveryCode", e.recoveryCodes().get(0)))
                .getResponse().getStatus()).as("recovery code reuse").isEqualTo(401);

        String ch3 = login(s.treasurer().getEmail()).get("mfaToken").asText();
        for (int i = 0; i < 5; i++) {
            assertThat(postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", ch3, "code", "000000")).getResponse().getStatus())
                    .isEqualTo(401);
        }
        MvcResult burnt = postJson("/api/v1/auth/mfa/verify", null, Map.of("mfaToken", ch3, "code", code(e.secret(), 1)));
        assertThat(body(burnt).get("code").asText()).isEqualTo("MFA_CHALLENGE_INVALID");

        Integer used = jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'MFA_RECOVERY_CODE_USED'", Integer.class);
        assertThat(used).isEqualTo(1);
    }

    @Test
    void platformRoutesNeedAVerifiedSuperAdminWhoCanResetALostDevice() throws Exception {
        Fixtures.Society s = fixtures.society("MFA-C");
        fixtures.superAdmin("ops@example.org");
        String plain = login("ops@example.org").get("accessToken").asText();
        mvc.perform(get("/api/v1/platform/apartments").header("Authorization", "Bearer " + plain)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("MFA_REQUIRED"));
        Enrolment ops = enrol(plain);
        mvc.perform(get("/api/v1/platform/apartments").header("Authorization", "Bearer " + ops.accessToken())).andExpect(status().isOk());

        // Admin enrols, then loses the device: the platform operator resets it (audited) and the admin's sessions end.
        Enrolment admin = enrol(login(s.admin().getEmail()).get("accessToken").asText());
        assertThat(postJson("/api/v1/platform/mfa-resets", admin.accessToken(), Map.of("identifier", "ops@example.org"))
                .getResponse().getStatus()).as("society admin cannot reset").isEqualTo(403);
        assertThat(postJson("/api/v1/platform/mfa-resets", ops.accessToken(), Map.of("identifier", s.admin().getEmail()))
                .getResponse().getStatus()).isEqualTo(204);
        JsonNode again = login(s.admin().getEmail());
        assertThat(again.has("accessToken")).as("MFA off after reset: password login, must enrol again").isTrue();
        mvc.perform(get("/api/v1/apartments/" + s.id() + "/flats").header("Authorization", "Bearer " + again.get("accessToken").asText()))
                .andExpect(jsonPath("$.code").value("MFA_REQUIRED"));
        Integer revoked = jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL AND mfa",
                Integer.class, s.admin().getId());
        assertThat(revoked).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'MFA_RESET_BY_PLATFORM'", Integer.class))
                .isEqualTo(1);
    }
}
