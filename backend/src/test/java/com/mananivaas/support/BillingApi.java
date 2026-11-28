package com.mananivaas.support;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Thin wrapper over the M2 endpoints for integration tests. Throws if the status is unexpected. */
public class BillingApi {
    private final MockMvc mvc;
    private final ObjectMapper json;
    private final String base;
    private final String token;

    public BillingApi(MockMvc mvc, ObjectMapper json, UUID apartmentId, String token) {
        this.mvc = mvc;
        this.json = json;
        this.base = "/api/v1/apartments/" + apartmentId;
        this.token = token;
    }

    public BillingApi as(String otherToken) {
        return new BillingApi(mvc, json, UUID.fromString(base.substring(base.lastIndexOf('/') + 1)), otherToken);
    }

    public MvcResult post(String path, Object body, String idemKey) throws Exception {
        var rb = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(base + path)
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{}" : json.writeValueAsString(body));
        if (idemKey != null) {
            rb.header("Idempotency-Key", idemKey);
        }
        return mvc.perform(rb).andReturn();
    }

    public MvcResult getRaw(String path) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(base + path)
                .header("Authorization", "Bearer " + token)).andReturn();
    }

    public JsonNode ok(MvcResult r) throws Exception {
        int s = r.getResponse().getStatus();
        if (s < 200 || s >= 300) {
            throw new AssertionError("HTTP " + s + ": " + r.getResponse().getContentAsString());
        }
        return json.readTree(r.getResponse().getContentAsString());
    }

    public JsonNode get(String path) throws Exception {
        return ok(getRaw(path));
    }

    public UUID account(String name, String type, String opening) throws Exception {
        return UUID.fromString(ok(post("/accounts", Map.of("name", name, "type", type, "openingDate", "2026-01-01",
                "openingBalance", opening), null)).get("id").asText());
    }

    public JsonNode fixedRule(String amount, int dueDay, String from) throws Exception {
        return ok(post("/billing-rules", Map.of("calculation", "FIXED", "amount", amount, "dueDay", dueDay, "effectiveFrom", from), null));
    }

    public JsonNode generate(String period) throws Exception {
        return ok(post("/invoices/generate", Map.of("period", period), "gen-" + UUID.randomUUID()));
    }

    public MvcResult recordRaw(UUID flatId, String amount, String method, String reference, UUID accountId, boolean confirmNow,
                               String idemKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("flatId", flatId);
        body.put("amount", amount);
        body.put("method", method);
        body.put("reference", reference);
        body.put("paidOn", "2026-11-05");
        body.put("accountId", accountId);
        body.put("confirmNow", confirmNow);
        return post("/payments/manual", body, idemKey);
    }

    public JsonNode record(UUID flatId, String amount, String method, String reference, UUID accountId, boolean confirmNow) throws Exception {
        return ok(recordRaw(flatId, amount, method, reference, accountId, confirmNow, "pay-" + UUID.randomUUID()));
    }

    public JsonNode confirm(String paymentId) throws Exception {
        return ok(post("/payments/" + paymentId + "/confirm", null, null));
    }
}
