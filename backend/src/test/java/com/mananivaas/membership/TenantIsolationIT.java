package com.mananivaas.membership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;

import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;

/**
 * Spec §10 negative tests: tenant A cannot reach B by guessed IDs; residents cannot see neighbours;
 * roles are enforced; super admin has no implicit tenant access.
 */
class TenantIsolationIT extends AbstractIntegrationTest {

    Fixtures.Society a;
    Fixtures.Society b;
    String adminA;

    @BeforeEach
    void setUp() throws Exception {
        a = fixtures.society("SOC-A");
        b = fixtures.society("SOC-B");
        adminA = fixtures.login(mvc, a.admin().getEmail());
    }

    private int statusOf(RequestBuilder rb) throws Exception {
        return mvc.perform(rb).andReturn().getResponse().getStatus();
    }

    private static String bearer(String t) {
        return "Bearer " + t;
    }

    @Test
    void adminOfAGets404ForEveryRouteOfB() throws Exception {
        String base = "/api/v1/apartments/" + b.id();
        List<RequestBuilder> probes = List.of(
                get(base + "/settings"),
                get(base + "/flats"),
                get(base + "/flats/" + b.flat1().getId()),
                get(base + "/blocks"),
                get(base + "/members"),
                get(base + "/members/" + b.adminMembership().getId()),
                get(base + "/audit-events"),
                get(base + "/imports/" + UUID.randomUUID()),
                post(base + "/flats").contentType(MediaType.APPLICATION_JSON).content("{\"flatCode\":\"999\"}"),
                post(base + "/members").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"X\",\"email\":\"x@x.test\",\"role\":\"APARTMENT_ADMIN\"}"),
                patch(base + "/settings").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Hacked\",\"version\":0}"),
                multipart(base + "/imports/preview").file(new MockMultipartFile("file", "f.csv", "text/csv",
                        "flat_code\n1\n".getBytes(StandardCharsets.UTF_8))));
        for (RequestBuilder p : probes) {
            MvcResult r = mvc.perform(withAuth(p, adminA)).andReturn();
            assertThat(r.getResponse().getStatus()).as(r.getRequest().getMethod() + " " + r.getRequest().getRequestURI()).isEqualTo(404);
            assertThat(read(r.getResponse().getContentAsString()).get("code").asText()).isEqualTo("TENANT_NOT_FOUND");
        }
        assertThat(jdbc.queryForObject("SELECT name FROM apartments WHERE id = ?", String.class, b.id())).isEqualTo("Society SOC-B");
    }

    @Test
    void guessedForeignIdsThroughOwnTenantRouteAre404() throws Exception {
        String base = "/api/v1/apartments/" + a.id();
        mvc.perform(get(base + "/flats/" + b.flat1().getId()).header("Authorization", bearer(adminA)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("FLAT_NOT_FOUND"));
        mvc.perform(get(base + "/members/" + b.adminMembership().getId()).header("Authorization", bearer(adminA)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("MEMBER_NOT_FOUND"));
        mvc.perform(patch(base + "/flats/" + b.flat1().getId()).header("Authorization", bearer(adminA))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false,\"version\":0}"))
                .andExpect(status().isNotFound());
        // Assigning a member of A to a flat of B through A's route
        mvc.perform(post(base + "/flats/" + b.flat1().getId() + "/members").header("Authorization", bearer(adminA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("membershipId", a.resident1Membership().getId(), "relationship", "OWNER"))))
                .andExpect(status().isNotFound());
        // Creating a flat in A that references B's block
        UUID blockOfB = jdbc.queryForObject("SELECT id FROM blocks WHERE apartment_id = ?", UUID.class, b.id());
        mvc.perform(post(base + "/flats").header("Authorization", bearer(adminA)).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("blockId", blockOfB, "flatCode", "201"))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("BLOCK_NOT_FOUND"));
    }

    @Test
    void residentSeesOnlyOwnFlatAndNoMemberData() throws Exception {
        String r1 = fixtures.login(mvc, a.resident1().getEmail());
        String base = "/api/v1/apartments/" + a.id();
        mvc.perform(get(base + "/flats").header("Authorization", bearer(r1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(a.flat1().getId().toString()));
        mvc.perform(get(base + "/flats/" + a.flat1().getId()).header("Authorization", bearer(r1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occupants").isEmpty());
        // Neighbour's flat: indistinguishable from non-existent.
        mvc.perform(get(base + "/flats/" + a.flat2().getId()).header("Authorization", bearer(r1)))
                .andExpect(status().isNotFound());
        assertThat(statusOf(get(base + "/members").header("Authorization", bearer(r1)))).isEqualTo(403);
        assertThat(statusOf(get(base + "/audit-events").header("Authorization", bearer(r1)))).isEqualTo(403);
        assertThat(statusOf(post(base + "/flats").header("Authorization", bearer(r1))
                .contentType(MediaType.APPLICATION_JSON).content("{\"flatCode\":\"999\"}"))).isEqualTo(403);
        mvc.perform(get(base + "/settings").header("Authorization", bearer(r1))).andExpect(status().isOk());
    }

    @Test
    void treasurerCanReadMembersButNotChangeThem() throws Exception {
        String t = fixtures.login(mvc, a.treasurer().getEmail());
        String base = "/api/v1/apartments/" + a.id();
        mvc.perform(get(base + "/members").header("Authorization", bearer(t))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(4));
        mvc.perform(get(base + "/flats").header("Authorization", bearer(t))).andExpect(jsonPath("$.totalElements").value(2));
        assertThat(statusOf(post(base + "/members").header("Authorization", bearer(t)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"X\",\"email\":\"x@x.test\",\"role\":\"RESIDENT\"}"))).isEqualTo(403);
        assertThat(statusOf(patch(base + "/settings").header("Authorization", bearer(t)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"New\",\"version\":0}"))).isEqualTo(403);
    }

    @Test
    void superAdminHasNoImplicitTenantAccessAndOthersCannotUsePlatformRoutes() throws Exception {
        fixtures.superAdmin("ops@platform.test");
        String sa = fixtures.login(mvc, "ops@platform.test");
        mvc.perform(get("/api/v1/apartments/" + a.id() + "/flats").header("Authorization", bearer(sa)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/platform/apartments").header("Authorization", bearer(sa)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].flatCount").value(2));
        mvc.perform(get("/api/v1/platform/apartments").header("Authorization", bearer(adminA)))
                .andExpect(status().isForbidden());
    }

    @Test
    void revokingMembershipTakesEffectImmediately() throws Exception {
        String r1 = fixtures.login(mvc, a.resident1().getEmail());
        String base = "/api/v1/apartments/" + a.id();
        mvc.perform(get(base + "/settings").header("Authorization", bearer(r1))).andExpect(status().isOk());
        mvc.perform(patch(base + "/members/" + a.resident1Membership().getId()).header("Authorization", bearer(adminA))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"REVOKED\",\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"));
        // Same, still-unexpired access token: access is gone.
        mvc.perform(get(base + "/settings").header("Authorization", bearer(r1))).andExpect(status().isNotFound());
    }

    @Test
    void suspendedSocietyIsReadOnly() throws Exception {
        fixtures.superAdmin("ops@platform.test");
        String sa = fixtures.login(mvc, "ops@platform.test");
        mvc.perform(patch("/api/v1/platform/apartments/" + a.id() + "/status").header("Authorization", bearer(sa))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SUSPENDED\",\"reason\":\"Non-payment (test)\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));
        String base = "/api/v1/apartments/" + a.id();
        mvc.perform(get(base + "/flats").header("Authorization", bearer(adminA))).andExpect(status().isOk());
        mvc.perform(post(base + "/flats").header("Authorization", bearer(adminA)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"flatCode\":\"999\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("TENANT_SUSPENDED"));
    }

    private static RequestBuilder withAuth(RequestBuilder rb, String token) {
        if (rb instanceof org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder m) {
            return m.header("Authorization", "Bearer " + token);
        }
        throw new IllegalArgumentException();
    }
}
