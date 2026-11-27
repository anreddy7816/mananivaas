package com.mananivaas.common.util;

/**
 * Neutralizes spreadsheet formula injection (CWE-1236) and quotes CSV fields. Any cell starting
 * with = + - @ TAB or CR is prefixed with a single quote so spreadsheet apps treat it as text.
 */
public final class CsvSafe {
    private CsvSafe() {
    }

    public static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String s = value.toString();
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r") || s.startsWith("'")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    public static String row(Object... values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(cell(values[i]));
        }
        return sb.append("\r\n").toString();
    }
}
