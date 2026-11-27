package com.mananivaas.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mananivaas.identity.User;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

class AuthIT extends AbstractIntegrationTest {
    private static final String TEST_SECRET = "test-only-secret-0123456789abcdef0123456789";

    @Autowired
    UserRepository users;

    private MvcResult login(String identifier, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("identifier", identifier, "password", password)))).andReturn();
    }

    private static String refreshCookieValue(MvcResult r) {
        String setCookie = r.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1/auth").contains("Secure");
        return setCookie.substring("ma_refresh=".length(), setCookie.indexOf(';'));
    }

    private MvcResult refresh(String cookie) throws Exception {
        return mvc.perform(post("/api/v1/auth/refresh").header("X-Requested-With", "myapartment")
                .cookie(new Cookie("ma_refresh", cookie))).andReturn();
    }

    @Test
    void loginIssuesShortLivedAccessTokenAndHttpOnlyRefreshCookie() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        MvcResult r = login("RAVI@example.test", Fixtures.PASSWORD);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        var body = read(r.getResponse().getContentAsString());
        assertThat(body.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(body.get("tokenType").asText()).isEqualTo("Bearer");
        refreshCookieValue(r);

        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + body.get("accessToken").asText()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("ravi@example.test"))
                .andExpect(jsonPath("$.superAdmin").value(false));
    }

    @Test
    void wrongPasswordUnknownUserAndInactiveUserGetTheSameGenericError() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        for (MvcResult r : List.of(login("ravi@example.test", "wrong-password-1"), login("nobody@example.test", "whatever-123"))) {
            assertThat(r.getResponse().getStatus()).isEqualTo(401);
            assertThat(read(r.getResponse().getContentAsString()).get("code").asText()).isEqualTo("AUTH_INVALID_CREDENTIALS");
        }
        User invited = new User("Invited", "invited@example.test", null, "en-IN");
        users.save(invited);
        assertThat(read(login("invited@example.test", "anything-12").getResponse().getContentAsString()).get("code").asText())
                .isEqualTo("AUTH_INVALID_CREDENTIALS");
    }

    @Test
    void refreshRotatesAndReuseRevokesTheWholeFamily() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        String c1 = refreshCookieValue(login("ravi@example.test", Fixtures.PASSWORD));

        MvcResult r2 = refresh(c1);
        assertThat(r2.getResponse().getStatus()).isEqualTo(200);
        String c2 = refreshCookieValue(r2);
        assertThat(c2).isNotEqualTo(c1);

        // Replaying the rotated token signals theft: it fails and revokes c2 as well.
        MvcResult replay = refresh(c1);
        assertThat(replay.getResponse().getStatus()).isEqualTo(401);
        assertThat(replay.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
        assertThat(refresh(c2).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void refreshAndLogoutRequireCsrfHeader() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        String c1 = refreshCookieValue(login("ravi@example.test", Fixtures.PASSWORD));
        mvc.perform(post("/api/v1/auth/refresh").cookie(new Cookie("ma_refresh", c1)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_HEADER_MISSING"));
        mvc.perform(post("/api/v1/auth/logout").cookie(new Cookie("ma_refresh", c1)))
                .andExpect(status().isForbidden());
    }

    @Test
    void logoutRevokesRefreshToken() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        String c1 = refreshCookieValue(login("ravi@example.test", Fixtures.PASSWORD));
        mvc.perform(post("/api/v1/auth/logout").header("X-Requested-With", "myapartment").cookie(new Cookie("ma_refresh", c1)))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("Max-Age=0")));
        assertThat(refresh(c1).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void loginIsRateLimited() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        int last = 0;
        for (int i = 0; i < 21; i++) {
            last = login("ravi@example.test", "wrong-password-" + i).getResponse().getStatus();
        }
        assertThat(last).isEqualTo(429);
    }

    @Test
    void rejectsTamperedExpiredForeignAudienceAndUnsignedTokens() throws Exception {
        User u = fixtures.activeUser("Ravi", "ravi@example.test");
        String good = signed(u, "myapartment-test", "myapartment-test-api", Instant.now().plusSeconds(300), TEST_SECRET);
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + good)).andExpect(status().isOk());

        String expired = signed(u, "myapartment-test", "myapartment-test-api", Instant.now().minusSeconds(3600), TEST_SECRET);
        String otherEnvAudience = signed(u, "myapartment-test", "myapartment-prod-api", Instant.now().plusSeconds(300), TEST_SECRET);
        String otherIssuer = signed(u, "someone-else", "myapartment-test-api", Instant.now().plusSeconds(300), TEST_SECRET);
        String wrongKey = signed(u, "myapartment-test", "myapartment-test-api", Instant.now().plusSeconds(300),
                "another-secret-0123456789abcdef0123456789");
        String tampered = good.substring(0, good.length() - 3) + (good.endsWith("AAA") ? "BBB" : "AAA");
        String unsigned = new PlainJWT(new JWTClaimsSet.Builder().subject(u.getId().toString()).issuer("myapartment-test")
                .audience("myapartment-test-api").expirationTime(Date.from(Instant.now().plusSeconds(300))).build()).serialize();

        for (String bad : List.of(expired, otherEnvAudience, otherIssuer, wrongKey, tampered, unsigned)) {
            mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + bad))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    @Test
    void passwordResetFlowIsSingleUseAndRevokesSessions() throws Exception {
        fixtures.activeUser("Ravi", "ravi@example.test");
        String cookie = refreshCookieValue(login("ravi@example.test", Fixtures.PASSWORD));

        mvc.perform(post("/api/v1/auth/password-reset/request").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("identifier", "ravi@example.test")))).andExpect(status().isAccepted());
        // Unknown account: same response, no email.
        mvc.perform(post("/api/v1/auth/password-reset/request").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("identifier", "ghost@example.test")))).andExpect(status().isAccepted());
        assertThat(mailbox.sent()).hasSize(1);

        String token = lastEmailToken("ravi@example.test");
        mvc.perform(post("/api/v1/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("token", token, "newPassword", "short")))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("token", token, "newPassword", "A-new-password-42")))).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("token", token, "newPassword", "Another-pass-43"))))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        assertThat(refresh(cookie).getResponse().getStatus()).isEqualTo(401);
        assertThat(login("ravi@example.test", "A-new-password-42").getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'PASSWORD_RESET_COMPLETED'", Long.class)).isEqualTo(1);
    }

    @Test
    void problemDetailsCarryCodeAndCorrelationIdButNoStackTrace() throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").header("X-Correlation-Id", "test-correlation-1234")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"identifier\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-Correlation-Id", "test-correlation-1234"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").value("test-correlation-1234"))
                .andExpect(jsonPath("$.errors[0].field").exists())
                .andReturn();
        String body = r.getResponse().getContentAsString();
        assertThat(body).doesNotContain("Exception").doesNotContain("at com.");
        assertThat(r.getResponse().getContentType()).contains("application/problem+json");

        mvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    private static String signed(User u, String iss, String aud, Instant exp, String secret) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().subject(u.getId().toString()).issuer(iss).audience(aud)
                .issueTime(Date.from(exp.minusSeconds(900))).expirationTime(Date.from(exp)).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
