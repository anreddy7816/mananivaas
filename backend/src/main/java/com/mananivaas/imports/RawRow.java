package com.mananivaas.imports;

import java.util.Map;

/** One spreadsheet data row; {@code rowNumber} is the 1-based line as the user sees it (header = 1). */
public record RawRow(int rowNumber, Map<String, String> values) {
    public String get(String column) {
        String v = values.get(column);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
