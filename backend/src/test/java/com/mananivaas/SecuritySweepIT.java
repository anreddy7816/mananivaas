package com.mananivaas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * M6 security review, automated: every registered endpoint is called (a) by a member of another society —
 * every tenant route must answer 404 TENANT_NOT_FOUND without revealing anything — and (b) without a token —
 * everything except the explicitly public routes must answer 401. New endpoints are covered automatically.
 */
class SecuritySweepIT extends AbstractIntegrationTest {

    /** Routes that are public by design (spec §6): auth flows, provider webhooks (signature-authenticated), health. */
    static final Set<String> PUBLIC = Set.of(
            "POST /api/v1/auth/login", "POST /api/v1/auth/refresh", "POST /api/v1/auth/logout", "POST /api/v1/auth/invite/accept",
            "POST /api/v1/auth/password-reset/request", "POST /api/v1/auth/password-reset/confirm", "POST /api/v1/auth/mfa/verify",
            "POST /api/v1/webhooks/payments/{provider}");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    /** {@code query}: required request parameters from the mapping; {@code multipart}: the mapping consumes form data. */
    record Endpoint(HttpMethod method, String pattern, String query, boolean multipart) {
        String key() {
            return method.name() + " " + pattern;
        }
    }

    List<Endpoint> endpoints() {
        List<Endpoint> out = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, ?> e : mappings.getHandlerMethods().entrySet()) {
            RequestMappingInfo info = e.getKey();
            Set<String> patterns = info.getPathPatternsCondition() == null ? Set.of() : info.getPathPatternsCondition().getPatternValues();
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            String query = info.getParamsCondition().getExpressions().stream().filter(x -> !x.isNegated())
                    .map(x -> x.getName() + "=x").reduce((x, y) -> x + "&" + y).map(q -> "?" + q).orElse("");
            boolean multipart = info.getConsumesCondition().getConsumableMediaTypes().contains(MediaType.MULTIPART_FORM_DATA);
            for (String p : patterns) {
                if (!p.startsWith("/api/")) {
                    continue;
                }
                for (RequestMethod m : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    out.add(new Endpoint(HttpMethod.valueOf(m.name()), p, query, multipart));
                }
            }
        }
        assertThat(out).hasSizeGreaterThan(80);
        return out;
    }

    static String fill(String pattern, UUID apartmentId) {
        return pattern.replace("{apartmentId}", apartmentId.toString()).replace("{provider}", "mock")
                .replaceAll("\\{checkoutRef}", "mock_order_x").replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
    }

    static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder call(Endpoint e, UUID apartmentId) {
        String url = fill(e.pattern(), apartmentId) + e.query();
        if (e.multipart()) {
            return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(e.method(), url)
                    .file(new org.springframework.mock.web.MockMultipartFile("file", "x.csv", "text/csv", "a,b".getBytes()))
                    .param("accountId", UUID.randomUUID().toString()).param("mapping", "{}");
        }
        return request(e.method(), url).contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    @Test
    void everyTenantRouteHidesAnotherSocietyFromNonMembers() throws Exception {
        Fixtures.Society a = fixtures.society("SWEEP-A");
        Fixtures.Society b = fixtures.society("SWEEP-B");
        String outsider = fixtures.login(mvc, b.admin().getEmail());
        List<String> leaks = new ArrayList<>();
        int checked = 0;
        for (Endpoint e : endpoints()) {
            if (!e.pattern().startsWith("/api/v1/apartments/{apartmentId}")) {
                continue;
            }
            checked++;
            MvcResult r = mvc.perform(call(e, a.id()).header("Authorization", "Bearer " + outsider)
                    .header("Idempotency-Key", "sweep-" + UUID.randomUUID())).andReturn();
            String body = r.getResponse().getContentAsString();
            if (r.getResponse().getStatus() != 404 || !body.contains("TENANT_NOT_FOUND")) {
                leaks.add(e.key() + " -> " + r.getResponse().getStatus());
            }
        }
        assertThat(checked).isGreaterThan(70);
        assertThat(leaks).as("tenant routes reachable by another society's admin").isEmpty();
    }

    @Test
    void everythingButPublicRoutesRequiresAToken() throws Exception {
        List<String> open = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            if (PUBLIC.contains(e.key())) {
                continue;
            }
            MvcResult r = mvc.perform(call(e, UUID.randomUUID())).andReturn();
            if (r.getResponse().getStatus() != 401) {
                open.add(e.key() + " -> " + r.getResponse().getStatus());
            }
        }
        assertThat(open).as("endpoints reachable without authentication").isEmpty();
    }

    @Test
    void operationalEndpointsAreNotExposedToSignedInUsers() throws Exception {
        Fixtures.Society s = fixtures.society("SWEEP-C");
        String resident = fixtures.login(mvc, s.resident1().getEmail());
        for (String path : List.of("/actuator/info", "/actuator/env", "/actuator/beans", "/actuator/metrics")) {
            int status = mvc.perform(request(HttpMethod.GET, path).header("Authorization", "Bearer " + resident)).andReturn()
                    .getResponse().getStatus();
            assertThat(status).as(path).isIn(403, 404);
        }
        assertThat(mvc.perform(request(HttpMethod.GET, "/actuator/health")).andReturn().getResponse().getStatus()).isEqualTo(200);
        // platform routes: a society admin is not a platform operator
        String admin = fixtures.login(mvc, s.admin().getEmail());
        for (String path : List.of("/api/v1/platform/apartments", "/api/v1/platform/gateway-accounts")) {
            assertThat(mvc.perform(request(HttpMethod.GET, path).header("Authorization", "Bearer " + admin)).andReturn()
                    .getResponse().getStatus()).as(path).isEqualTo(403);
        }
    }
}
