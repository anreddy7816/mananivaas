package com.mananivaas.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

import com.mananivaas.audit.AuditService;

class AuditRedactionTest {
    @Test
    void redactsSecretsButKeepsOrdinaryFields() {
        Map<String, Object> out = AuditService.redact(Map.of(
                "role", "TREASURER", "passwordHash", "x", "inviteToken", "y", "clientSecret", "z", "bank_account_number", "1"));
        assertThat(out).containsEntry("role", "TREASURER")
                .containsEntry("passwordHash", "[REDACTED]")
                .containsEntry("inviteToken", "[REDACTED]")
                .containsEntry("clientSecret", "[REDACTED]")
                .containsEntry("bank_account_number", "[REDACTED]");
    }
}
