package com.mananivaas.membership;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import com.mananivaas.identity.User;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;

class MembersIT extends AbstractIntegrationTest {

    @Autowired
    UserRepository users;

    Fixtures.Society s;
    String admin;
    String base;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("MEM-A");
        admin = fixtures.login(mvc, s.admin().getEmail());
        base = "/api/v1/apartments/" + s.id();
    }

    @Test
    void inviteAcceptActivatesMembershipAndIsSingleUse() throws Exception {
        String body = toJson(Map.of("fullName", "Lakshmi", "email", "Lakshmi@Example.test", "role", "RESIDENT",
                "flatAssignments", List.of(Map.of("flatId", s.flat2().getId(), "relationship", "TENANT", "billingResponsible", false))));
        mvc.perform(post(base + "/members").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("INVITED"))
                .andExpect(jsonPath("$.email").value("lakshmi@example.test"))
                .andExpect(jsonPath("$.flats[0].flatLabel").value("A-102"))
                .andExpect(jsonPath("$.invitation.deliveryStatus").value("PENDING"));
        // Email is sent after commit, then the delivery status is recorded.
        assertThat(jdbc.queryForObject("SELECT delivery_status FROM invitations i JOIN users u ON u.id = i.user_id WHERE u.email = ?",
                String.class, "lakshmi@example.test")).isEqualTo("SENT");

        String token = lastEmailToken("lakshmi@example.test");
        // Invited user cannot log in yet.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("identifier", "lakshmi@example.test", "password", "Whatever-123")))).andExpect(status().isUnauthorized());

        mvc.perform(post("/api/v1/auth/invite/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("token", token, "password", "Lakshmi-pass-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apartmentId").value(s.id().toString()))
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
        mvc.perform(post("/api/v1/auth/invite/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("token", token, "password", "Lakshmi-pass-2"))))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        String resident = fixtures.loginWith(mvc, "lakshmi@example.test", "Lakshmi-pass-1");
        mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + resident))
                .andExpect(jsonPath("$.memberships[0].roles[0]").value("RESIDENT"))
                .andExpect(jsonPath("$.memberships[0].flats[0].label").value("A-102"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action IN ('MEMBERSHIP_CREATED','INVITATION_ISSUED','INVITATION_ACCEPTED','FLAT_ASSIGNED') AND apartment_id = ?",
                Long.class, s.id())).isEqualTo(4);
    }

    @Test
    void adminCannotAttachTheirEmailToAnExistingPersonsAccount() throws Exception {
        // resident1 exists with email only. An admin supplies resident1's email plus a different mobile.
        String body = toJson(Map.of("fullName", "Impostor", "email", s.resident1().getEmail(), "mobile", "9876500000", "role", "TREASURER"));
        mvc.perform(post(base + "/members").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        User r1 = users.findById(s.resident1().getId()).orElseThrow();
        assertThat(r1.getMobile()).isNull();
        assertThat(r1.getFullName()).isEqualTo(s.resident1().getFullName());
        // The invitation goes to the existing person's own address.
        lastEmailToken(s.resident1().getEmail());

        // Email of one person + mobile of another -> conflict.
        jdbc.update("UPDATE users SET mobile = '+919876511111' WHERE id = ?", s.resident2().getId());
        mvc.perform(post(base + "/members").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("fullName", "Mix", "email", s.resident1().getEmail(), "mobile", "9876511111", "role", "RESIDENT"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDENTITY_CONFLICT"));
    }

    @Test
    void duplicateRoleAndLastAdminAreRejected() throws Exception {
        mvc.perform(post(base + "/members").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("fullName", "X", "email", s.resident1().getEmail(), "role", "RESIDENT"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXISTS"));
        mvc.perform(patch(base + "/members/" + s.adminMembership().getId()).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"REVOKED\",\"version\":0}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("LAST_ADMIN"));
    }

    @Test
    void staleVersionIsRejected() throws Exception {
        mvc.perform(patch(base + "/flats/" + s.flat1().getId()).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"areaSqft\":1150.00,\"version\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.areaSqft").value("1150.00"));
        mvc.perform(patch(base + "/flats/" + s.flat1().getId()).header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"areaSqft\":1200.00,\"version\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    void secondBillingResponsibleOnSameFlatIsRejected() throws Exception {
        mvc.perform(post(base + "/members").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("fullName", "Tenant", "email", "tenant@x.test", "role", "RESIDENT",
                                "flatAssignments", List.of(Map.of("flatId", s.flat1().getId(), "relationship", "TENANT", "billingResponsible", true))))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BILLING_RESPONSIBLE_EXISTS"));
        // Whole request rolled back: no orphan user/membership.
        assertThat(users.findByEmail("tenant@x.test")).isEmpty();
    }

    @Test
    void platformCreatesSocietyAndInvitesItsFirstAdmin() throws Exception {
        fixtures.superAdmin("ops@platform.test");
        String sa = fixtures.login(mvc, "ops@platform.test");
        String created = mvc.perform(post("/api/v1/platform/apartments").header("Authorization", "Bearer " + sa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", "Sunrise Enclave", "code", "sun-01", "defaultLocale", "te-IN",
                                "adminFullName", "Sunrise Admin", "adminEmail", "admin@sunrise.test"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("SUN-01"))
                .andReturn().getResponse().getContentAsString();
        String id = read(created).get("id").asText();
        assertThat(mailbox.sent().get(mailbox.sent().size() - 1).locale()).isEqualTo("te-IN");

        String token = lastEmailToken("admin@sunrise.test");
        mvc.perform(post("/api/v1/auth/invite/accept").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("token", token, "password", "Sunrise-admin-1")))).andExpect(status().isOk());
        String newAdmin = fixtures.loginWith(mvc, "admin@sunrise.test", "Sunrise-admin-1");
        mvc.perform(get("/api/v1/apartments/" + id + "/settings").header("Authorization", "Bearer " + newAdmin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.defaultLocale").value("te-IN"));
        mvc.perform(post("/api/v1/platform/apartments").header("Authorization", "Bearer " + sa)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", "Dup", "code", "SUN-01", "adminFullName", "A", "adminEmail", "a@a.test"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("APARTMENT_CODE_EXISTS"));
    }
}
