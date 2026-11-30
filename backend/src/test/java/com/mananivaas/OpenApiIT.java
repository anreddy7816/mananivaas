package com.mananivaas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Role;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Contract of the generated OpenAPI document (spec §6): complete, unambiguous and in line with the code. */
@TestPropertySource(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
class OpenApiIT extends AbstractIntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    private JsonNode spec() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return read(body);
    }

    private static void forEachOperation(JsonNode spec, BiConsumer<String, JsonNode> visit) {
        spec.path("paths").fields().forEachRemaining(p -> p.getValue().fields()
                .forEachRemaining(m -> visit.accept(m.getKey().toUpperCase() + " " + p.getKey(), m.getValue())));
    }

    private Map<String, HandlerMethod> handlers() {
        Map<String, HandlerMethod> out = new TreeMap<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (info.getPathPatternsCondition() != null) {
                info.getPathPatternsCondition().getPatternValues().stream().filter(p -> p.startsWith("/api/"))
                        .forEach(p -> info.getMethodsCondition().getMethods().forEach(m -> out.put(m.name() + " " + p, handler)));
            }
        });
        return out;
    }

    @Test
    void everyEndpointIsDocumented() throws Exception {
        JsonNode spec = spec();
        Set<String> declaredTags = new HashSet<>();
        spec.path("tags").forEach(t -> declaredTags.add(t.path("name").asText()));
        Set<String> documented = new HashSet<>();
        Set<String> ids = new HashSet<>();
        Set<String> open = new HashSet<>();
        List<String> problems = new ArrayList<>();
        forEachOperation(spec, (key, op) -> {
            documented.add(key);
            if (op.path("summary").asText().isBlank()) {
                problems.add(key + ": no summary");
            }
            if (op.path("tags").size() != 1 || !declaredTags.contains(op.path("tags").path(0).asText())) {
                problems.add(key + ": tags " + op.path("tags"));
            }
            if (!ids.add(op.path("operationId").asText())) {
                problems.add(key + ": duplicate operationId");
            }
            if (key.contains(" /api/v1/apartments/{apartmentId}") && !op.path("description").asText().contains("**Permission:**")) {
                problems.add(key + ": no @ApiPermission");
            }
            if (op.has("security") && op.path("security").isEmpty()) {
                open.add(key);
            } else if (!op.path("responses").has("401")) {
                problems.add(key + ": no 401");
            }
            int success = 0;
            for (String code : List.of("200", "201", "202", "204")) {
                JsonNode response = op.path("responses").path(code);
                success += response.isMissingNode() ? 0 : 1;
                if ((code.equals("200") || code.equals("201")) && !response.isMissingNode() && response.path("content").isEmpty()) {
                    problems.add(key + " " + code + ": no content");
                }
            }
            if (success != 1) {
                problems.add(key + ": " + success + " success responses");
            }
            op.path("responses").fields().forEachRemaining(r -> {
                if (r.getKey().charAt(0) >= '4' && !r.getValue().path("content").has("application/problem+json")) {
                    problems.add(key + " " + r.getKey() + ": not a problem response");
                }
            });
        });
        assertThat(problems).isEmpty();
        assertThat(documented).containsExactlyInAnyOrderElementsOf(handlers().keySet());
        assertThat(open).as("operations documented without authentication").isEqualTo(SecuritySweepIT.PUBLIC);
        assertThat(spec.path("components").path("securitySchemes").has("bearerAuth")).isTrue();
    }

    @Test
    void schemasAreDistinctAndMoneyIsAString() throws Exception {
        JsonNode spec = spec();
        JsonNode schemas = spec.path("components").path("schemas");
        // Same simple name, different types: by default springdoc would merge them.
        assertThat(schemas.has("ExpenseReasonRequest")).isTrue();
        assertThat(schemas.has("PaymentReasonRequest")).isTrue();
        assertThat(schemas.has("StatementReasonRequest")).isTrue();
        assertThat(schemas.has("AuthResetRequest")).isTrue();
        assertThat(schemas.has("MfaResetRequest")).isTrue();
        assertThat(schemas.path("ExpensePaymentView").path("properties").has("accountId")).isTrue();
        assertThat(schemas.has("PaymentView")).isTrue();

        JsonNode amount = schemas.path("ExpenseRequest").path("properties").path("amount");
        assertThat(amount.path("type").asText()).isEqualTo("string");
        assertThat(amount.path("format").asText()).isEqualTo("decimal");
        for (JsonNode type : spec.findValues("type")) {
            assertThat(type.asText()).as("decimals are documented as strings").isNotEqualTo("number");
        }
        for (String ref : spec.findValuesAsText("$ref")) {
            assertThat(schemas.has(ref.replace("#/components/schemas/", ""))).as(ref).isTrue();
        }
    }

    /** Two DTO classes must never end up under one schema name. */
    @Test
    void schemaNamesAreUniquePerClass() throws Exception {
        JsonNode schemas = spec().path("components").path("schemas");
        Map<String, Set<String>> propertiesByName = new HashMap<>();
        List<String> clashes = new ArrayList<>();
        for (HandlerMethod h : handlers().values()) {
            for (java.lang.reflect.Parameter p : h.getMethod().getParameters()) {
                if (p.isAnnotationPresent(org.springframework.web.bind.annotation.RequestBody.class)) {
                    check(p.getType(), schemas, propertiesByName, clashes);
                }
            }
            check(h.getMethod().getReturnType(), schemas, propertiesByName, clashes);
        }
        assertThat(clashes).isEmpty();
        assertThat(propertiesByName).hasSizeGreaterThan(50);
    }

    private static void check(Class<?> type, JsonNode schemas, Map<String, Set<String>> seen, List<String> clashes) {
        if (!type.isRecord() || type.getTypeParameters().length > 0) {
            return;
        }
        Set<String> expected = new HashSet<>();
        for (var c : type.getRecordComponents()) {
            expected.add(c.getName());
        }
        String owner = type.getEnclosingClass() == null ? "" : type.getEnclosingClass().getSimpleName().replaceFirst("(Service|Controller|Dtos)$", "");
        String name = type.getSimpleName().startsWith(owner) ? type.getSimpleName() : owner + type.getSimpleName();
        Set<String> actual = new HashSet<>();
        schemas.path(name).path("properties").fieldNames().forEachRemaining(actual::add);
        if (!actual.equals(expected)) {
            clashes.add(type.getName() + " as " + name + ": expected " + expected + ", documented " + actual);
        }
        seen.put(type.getName(), actual);
    }

    /**
     * {@code @ApiPermission} is documentation, so it could drift from what services enforce: a role it lists must never
     * be refused, and any other role must be. Requests rejected for their input before the check (400) prove nothing.
     */
    @Test
    void documentedPermissionsMatchEnforcement() throws Exception {
        Fixtures.Society s = fixtures.society("OPENAPI");
        Map<Role, String> tokens = Map.of(Role.APARTMENT_ADMIN, fixtures.login(mvc, s.admin().getEmail()),
                Role.TREASURER, fixtures.login(mvc, s.treasurer().getEmail()),
                Role.RESIDENT, fixtures.login(mvc, s.resident1().getEmail()));
        Map<String, HandlerMethod> handlers = handlers();
        JsonNode paths = spec().path("paths");
        List<String> wrong = new ArrayList<>();
        int proven = 0;
        for (Map.Entry<String, HandlerMethod> e : handlers.entrySet()) {
            ApiPermission documented = e.getValue().getMethodAnnotation(ApiPermission.class);
            if (documented == null) {
                continue;
            }
            String[] key = e.getKey().split(" ");
            boolean multipart = paths.path(key[1]).path(key[0].toLowerCase()).path("requestBody").path("content").has("multipart/form-data");
            String query = multipart ? "" : "?number=x&from=2026-01-01&to=2026-01-31&accountId=" + UUID.randomUUID();
            for (Map.Entry<Role, String> t : tokens.entrySet()) {
                MockHttpServletResponse r = mvc.perform(SecuritySweepIT
                        .call(new SecuritySweepIT.Endpoint(HttpMethod.valueOf(key[0]), key[1], query, multipart), s.id())
                        .header("Authorization", "Bearer " + t.getValue())
                        .header("Idempotency-Key", "openapi-" + UUID.randomUUID())).andReturn().getResponse();
                if (r.getStatus() == 400) {
                    continue;
                }
                boolean denied = r.getStatus() == 403 && r.getContentAsString().contains("PERMISSION_DENIED");
                boolean granted = documented.value().roles().contains(t.getKey());
                proven++;
                if (denied == granted) {
                    wrong.add(e.getKey() + " as " + t.getKey() + " -> " + r.getStatus() + ", documented " + documented.value());
                }
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(proven).as("permission checks that got past input validation").isGreaterThan(150);
    }

    @Test
    void onlySwaggerUiGetsTheRelaxedContentSecurityPolicy() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("script-src 'self'")));
        for (String path : List.of("/v3/api-docs", "/api/v1/me")) {
            mvc.perform(get(path)).andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"));
        }
    }
}
