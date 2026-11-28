package com.mananivaas.common.sequence;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gap-tolerant, tenant-scoped, unique document numbers ("INV-000123"). The upsert row-locks the
 * counter until the caller's transaction ends, so numbers are never duplicated; a rolled-back
 * transaction also rolls back its increment.
 */
@Service
public class DocumentNumbers {
    public enum Kind {
        INVOICE("INV"), PAYMENT("PAY"), TRANSFER("TRF"), RECEIPT("RCP"), ORDER("ORD"), EXPENSE("EXP");

        final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }
    }

    private final JdbcTemplate jdbc;

    public DocumentNumbers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String next(UUID apartmentId, Kind kind) {
        Long value = jdbc.queryForObject("""
                INSERT INTO document_sequences (apartment_id, kind, next_value) VALUES (?, ?, 2)
                ON CONFLICT (apartment_id, kind) DO UPDATE SET next_value = document_sequences.next_value + 1
                RETURNING next_value - 1
                """, Long.class, apartmentId, kind.name());
        return String.format("%s-%06d", kind.prefix, value);
    }
}
