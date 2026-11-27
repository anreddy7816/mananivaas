package com.mananivaas.common.util;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Normalization of login identifiers. Emails are lower-cased; Indian mobiles become +91XXXXXXXXXX. */
public final class Identifiers {
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$");
    private static final Pattern MOBILE_10 = Pattern.compile("^[6-9][0-9]{9}$");

    private Identifiers() {
    }

    public static Optional<String> normalizeEmail(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String v = raw.trim().toLowerCase(Locale.ROOT);
        return v.length() <= 254 && EMAIL.matcher(v).matches() ? Optional.of(v) : Optional.empty();
    }

    /** Accepts "9876543210", "+91 98765 43210", "091-9876543210", "919876543210". */
    public static Optional<String> normalizeMobile(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String digits = raw.replaceAll("[\\s()-]", "");
        if (digits.startsWith("+91")) {
            digits = digits.substring(3);
        } else if (digits.length() == 12 && digits.startsWith("91")) {
            digits = digits.substring(2);
        } else if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        return MOBILE_10.matcher(digits).matches() ? Optional.of("+91" + digits) : Optional.empty();
    }

    public static boolean looksLikeEmail(String raw) {
        return raw != null && raw.contains("@");
    }

    /** Masks for display/logging: "r***@example.com", "+91******3210". */
    public static String mask(String identifier) {
        if (identifier == null) {
            return null;
        }
        int at = identifier.indexOf('@');
        if (at > 0) {
            return identifier.charAt(0) + "***" + identifier.substring(at);
        }
        return identifier.length() > 4 ? "*".repeat(identifier.length() - 4) + identifier.substring(identifier.length() - 4) : "****";
    }
}
