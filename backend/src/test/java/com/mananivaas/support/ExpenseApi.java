package com.mananivaas.support;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;

/** M4 expense endpoints for integration tests. */
public final class ExpenseApi {
    private ExpenseApi() {
    }

    public static String category(BillingApi admin, String code, boolean water) throws Exception {
        return admin.ok(admin.post("/expense-categories", Map.of("code", code, "labelEn", code + " en", "labelTe", code + " te",
                "water", water), null)).get("id").asText();
    }

    public static String vendor(BillingApi api, String name) throws Exception {
        return api.ok(api.post("/vendors", Map.of("name", name), null)).get("id").asText();
    }

    public static MvcResult createRaw(BillingApi api, String categoryId, String vendorId, String payee, LocalDate date, String amount,
                                      String description, Integer litres) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("categoryId", categoryId);
        body.put("vendorId", vendorId);
        body.put("payeeName", payee);
        body.put("incurredDate", date.toString());
        body.put("amount", amount);
        body.put("description", description);
        if (litres != null) {
            body.put("tanker", Map.of("litres", litres));
        }
        return api.post("/expenses", body, null);
    }

    public static JsonNode create(BillingApi api, String categoryId, String vendorId, String payee, LocalDate date, String amount,
                                  String description, Integer litres) throws Exception {
        return api.ok(createRaw(api, categoryId, vendorId, payee, date, amount, description, litres));
    }

    public static JsonNode submit(BillingApi api, String id) throws Exception {
        return api.ok(api.post("/expenses/" + id + "/submit", null, null));
    }

    public static JsonNode approve(BillingApi api, String id) throws Exception {
        return api.ok(api.post("/expenses/" + id + "/approve", null, null));
    }

    public static MvcResult payRaw(BillingApi api, String id, UUID accountId, String amount, LocalDate paidOn, String method,
                                   String reference, String key) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountId", accountId);
        if (amount != null) {
            body.put("amount", amount);
        }
        body.put("paidOn", paidOn.toString());
        body.put("method", method);
        body.put("reference", reference);
        return api.post("/expenses/" + id + "/pay", body, key == null ? "exp-pay-" + UUID.randomUUID() : key);
    }

    /** Treasurer creates and submits, admin approves, treasurer pays in full by bank transfer. */
    public static JsonNode paidExpense(BillingApi treasurer, BillingApi admin, String categoryId, String vendorId, String payee,
                                       LocalDate date, String amount, String description, Integer litres, UUID bank, LocalDate paidOn)
            throws Exception {
        JsonNode e = create(treasurer, categoryId, vendorId, payee, date, amount, description, litres);
        submit(treasurer, e.get("id").asText());
        approve(admin, e.get("id").asText());
        return treasurer.ok(payRaw(treasurer, e.get("id").asText(), bank, null, paidOn, "BANK_TRANSFER", "UTR" + UUID.randomUUID().toString()
                .substring(0, 8), null));
    }
}
