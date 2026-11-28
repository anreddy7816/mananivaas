package com.mananivaas.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mananivaas.common.error.ApiException;

class BankStatementParserTest {
    static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void signedAmountColumnWithIndianFormattingAndDrCrSuffixes() {
        List<List<String>> rows = BankStatementParser.readCsv(("﻿Date,Amount,Ref\n"
                + "2026-11-05,\"1,25,000.00\",A1\n2026-11-06,59.00 Dr,\n2026-11-07,(10.50),\n2026-11-08,₹2500 Cr,\n")
                .getBytes(StandardCharsets.UTF_8));
        var m = new BankStatementParser.Mapping("Date", "yyyy-MM-dd", "Amount", null, null, "Ref", null);
        var lines = BankStatementParser.parse(rows, m, ACCOUNT);
        assertThat(lines).extracting(l -> l.amount().toPlainString()).containsExactly("125000.00", "-59.00", "-10.50", "2500.00");
        assertThat(lines.get(0).date()).isEqualTo(LocalDate.of(2026, 11, 5));
        assertThat(lines).allMatch(BankStatementParser.ParsedLine::valid);
    }

    @Test
    void identicalLinesGetDistinctButStableFingerprints() {
        byte[] csv = "Date,Amount\n05/11/2026,2500\n05/11/2026,2500\n".getBytes(StandardCharsets.UTF_8);
        var m = new BankStatementParser.Mapping("Date", "dd/MM/yyyy", "Amount", null, null, null, null);
        var a = BankStatementParser.parse(BankStatementParser.readCsv(csv), m, ACCOUNT);
        var b = BankStatementParser.parse(BankStatementParser.readCsv(csv), m, ACCOUNT);
        assertThat(a.get(0).fingerprint()).isNotEqualTo(a.get(1).fingerprint());
        assertThat(a).extracting(BankStatementParser.ParsedLine::fingerprint)
                .containsExactlyElementsOf(b.stream().map(BankStatementParser.ParsedLine::fingerprint).toList());
    }

    @Test
    void rejectsTooPreciseAmountsBothSidesAndImpossibleDates() {
        byte[] csv = "Date,Debit,Credit\n30/02/2026,,10\n01/03/2026,1.005,\n02/03/2026,5,5\n".getBytes(StandardCharsets.UTF_8);
        var m = new BankStatementParser.Mapping("Date", "dd/MM/yyyy", null, "Credit", "Debit", null, null);
        var lines = BankStatementParser.parse(BankStatementParser.readCsv(csv), m, ACCOUNT);
        assertThat(lines.get(0).errors()).containsExactly("DATE_INVALID");
        assertThat(lines.get(1).errors()).containsExactly("AMOUNT_INVALID");
        assertThat(lines.get(2).errors()).containsExactly("BOTH_CREDIT_AND_DEBIT");
    }

    @Test
    void mappingMustNameRealColumnsAndOneAmountStyle() {
        var rows = BankStatementParser.readCsv("Date,Amount,Credit,Debit\n01/03/2026,1,,\n".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> BankStatementParser.parse(rows,
                new BankStatementParser.Mapping("Date", "dd/MM/yyyy", "Amount", "Credit", "Debit", null, null), ACCOUNT))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("code", "MAPPING_INVALID");
        assertThatThrownBy(() -> BankStatementParser.parse(rows,
                new BankStatementParser.Mapping("When", "MM/dd/yyyy", "Amount", null, null, null, null), ACCOUNT))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> BankStatementParser.readCsv(new byte[]{(byte) 0xC3, (byte) 0x28}))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("code", "FILE_ENCODING_INVALID");
    }
}
