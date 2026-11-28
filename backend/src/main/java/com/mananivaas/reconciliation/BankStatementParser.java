package com.mananivaas.reconciliation;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.Tokens;

/**
 * Parses a bank statement CSV with an explicit, user-chosen column mapping (spec §2 reconciliation).
 * Banks differ, so nothing is guessed: the caller names the date column and format, and either a
 * signed amount column or separate credit/debit columns. Credits are positive, debits negative.
 */
public final class BankStatementParser {
    public static final int MAX_ROWS = 5000;
    private static final Set<String> DATE_FORMATS = Set.of("dd/MM/yyyy", "dd-MM-yyyy", "yyyy-MM-dd", "dd-MMM-yyyy", "dd/MM/yy");

    /** Column names refer to the header row. Either {@code amountColumn} or credit and debit columns. */
    public record Mapping(String dateColumn, String dateFormat, String amountColumn, String creditColumn, String debitColumn,
                          String referenceColumn, String descriptionColumn) {
    }

    public record ParsedLine(int lineNo, LocalDate date, BigDecimal amount, String reference, String description,
                             String fingerprint, List<String> errors) {
        public boolean valid() {
            return errors.isEmpty();
        }
    }

    private BankStatementParser() {
    }

    /** Returns all rows including the header as row 0. */
    public static List<List<String>> readCsv(byte[] content) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            throw ApiException.unprocessable("FILE_ENCODING_INVALID", "The file must be UTF-8 encoded CSV");
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        List<List<String>> rows = new ArrayList<>();
        try (CSVParser parser = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).setTrim(true).get()
                .parse(new StringReader(text))) {
            for (CSVRecord r : parser) {
                if (rows.size() > MAX_ROWS) {
                    throw ApiException.unprocessable("FILE_TOO_MANY_ROWS", "A statement may have at most " + MAX_ROWS + " rows");
                }
                List<String> row = new ArrayList<>();
                r.forEach(v -> row.add(v.length() > 300 ? v.substring(0, 300) : v));
                rows.add(row);
            }
        } catch (IOException | IllegalStateException | java.io.UncheckedIOException e) {
            throw ApiException.unprocessable("FILE_UNREADABLE", "The CSV file could not be read");
        }
        if (rows.size() < 2) {
            throw ApiException.unprocessable("FILE_EMPTY", "The statement has no transaction rows");
        }
        return rows;
    }

    public static void validateMapping(Mapping m, List<String> header) {
        List<ApiException.FieldError> errors = new ArrayList<>();
        if (m == null) {
            throw ApiException.badRequest("MAPPING_REQUIRED", "A column mapping is required");
        }
        requireColumn(errors, header, "dateColumn", m.dateColumn(), true);
        if (m.dateFormat() == null || !DATE_FORMATS.contains(m.dateFormat())) {
            errors.add(new ApiException.FieldError("dateFormat", "INVALID", "Use one of " + DATE_FORMATS));
        }
        boolean signed = m.amountColumn() != null && !m.amountColumn().isBlank();
        boolean split = (m.creditColumn() != null && !m.creditColumn().isBlank()) || (m.debitColumn() != null && !m.debitColumn().isBlank());
        if (signed == split) {
            errors.add(new ApiException.FieldError("amountColumn", "INVALID", "Map either an amount column or credit/debit columns"));
        } else if (signed) {
            requireColumn(errors, header, "amountColumn", m.amountColumn(), true);
        } else {
            requireColumn(errors, header, "creditColumn", m.creditColumn(), true);
            requireColumn(errors, header, "debitColumn", m.debitColumn(), true);
        }
        requireColumn(errors, header, "referenceColumn", m.referenceColumn(), false);
        requireColumn(errors, header, "descriptionColumn", m.descriptionColumn(), false);
        if (!errors.isEmpty()) {
            throw new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "MAPPING_INVALID",
                    "The column mapping does not match the file", errors);
        }
    }

    /**
     * Parses data rows (row 0 is the header). Identical lines get an occurrence number in their
     * fingerprint, so re-importing an overlapping statement maps each line to the same fingerprint.
     */
    public static List<ParsedLine> parse(List<List<String>> rows, Mapping m, UUID accountId) {
        List<String> header = rows.get(0);
        validateMapping(m, header);
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern(m.dateFormat().replace("yyyy", "uuuu").replace("yy", "uu"), Locale.ENGLISH)
                .withResolverStyle(ResolverStyle.STRICT);
        Map<String, Integer> occurrences = new HashMap<>();
        List<ParsedLine> out = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            List<String> errors = new ArrayList<>();
            LocalDate date = null;
            String rawDate = cell(row, header, m.dateColumn());
            try {
                date = rawDate == null ? null : LocalDate.parse(rawDate, fmt);
                if (date == null) {
                    errors.add("DATE_REQUIRED");
                }
            } catch (DateTimeParseException e) {
                errors.add("DATE_INVALID");
            }
            BigDecimal amount = null;
            try {
                if (m.amountColumn() != null && !m.amountColumn().isBlank()) {
                    amount = number(cell(row, header, m.amountColumn()));
                } else {
                    BigDecimal credit = number(cell(row, header, m.creditColumn()));
                    BigDecimal debit = number(cell(row, header, m.debitColumn()));
                    if (credit != null && credit.signum() != 0 && debit != null && debit.signum() != 0) {
                        errors.add("BOTH_CREDIT_AND_DEBIT");
                    } else if (credit != null && credit.signum() != 0) {
                        amount = credit.abs();
                    } else if (debit != null && debit.signum() != 0) {
                        amount = debit.abs().negate();
                    }
                }
                if (amount == null || amount.signum() == 0) {
                    if (!errors.contains("BOTH_CREDIT_AND_DEBIT")) {
                        errors.add("AMOUNT_REQUIRED");
                    }
                    amount = null;
                }
            } catch (NumberFormatException | ArithmeticException e) {
                errors.add("AMOUNT_INVALID");
                amount = null;
            }
            String ref = trimToNull(cell(row, header, m.referenceColumn()), 100);
            String desc = trimToNull(cell(row, header, m.descriptionColumn()), 300);
            String fingerprint = null;
            if (errors.isEmpty()) {
                String base = accountId + "|" + date + "|" + amount.toPlainString() + "|" + normalize(ref) + "|" + normalize(desc);
                int n = occurrences.merge(base, 1, Integer::sum);
                fingerprint = Tokens.sha256(base + "|" + n);
            }
            out.add(new ParsedLine(i, date, amount, ref, desc, fingerprint, List.copyOf(errors)));
        }
        return out;
    }

    /** Upper-case, alphanumerics only: used for fingerprints and reference matching. */
    public static String normalize(String s) {
        return s == null ? "" : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static BigDecimal number(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replace(",", "").replace("₹", "").replace("INR", "").trim();
        boolean negative = false;
        if (s.endsWith("Dr") || s.endsWith("DR")) {
            negative = true;
            s = s.substring(0, s.length() - 2).trim();
        } else if (s.endsWith("Cr") || s.endsWith("CR")) {
            s = s.substring(0, s.length() - 2).trim();
        }
        if (s.startsWith("(") && s.endsWith(")")) {
            negative = true;
            s = s.substring(1, s.length() - 1);
        }
        BigDecimal v = new BigDecimal(s);
        if (v.stripTrailingZeros().scale() > 2) {
            throw new NumberFormatException("too precise");
        }
        v = v.setScale(2, RoundingMode.UNNECESSARY);
        return negative ? v.negate() : v;
    }

    private static String cell(List<String> row, List<String> header, String column) {
        if (column == null || column.isBlank()) {
            return null;
        }
        int idx = header.indexOf(column);
        if (idx < 0 || idx >= row.size()) {
            return null;
        }
        String v = row.get(idx);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static void requireColumn(List<ApiException.FieldError> errors, List<String> header, String field, String column,
                                      boolean required) {
        if (column == null || column.isBlank()) {
            if (required) {
                errors.add(new ApiException.FieldError(field, "REQUIRED", field + " is required"));
            }
            return;
        }
        if (!header.contains(column)) {
            errors.add(new ApiException.FieldError(field, "UNKNOWN_COLUMN", "No column named " + column));
        }
    }

    private static String trimToNull(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
