package com.mananivaas.imports;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.mananivaas.common.util.Identifiers;
import com.mananivaas.membership.FlatMember;
import com.mananivaas.tenancy.FlatService;

/**
 * Pure validation of flat/member import rows. Database facts are supplied through {@link Existing}
 * so the rules are unit-testable and re-run identically at commit time.
 *
 * <p>Columns: block, flat_code*, area_sqft, member_name, member_email, member_mobile, relationship,
 * billing_responsible, occupancy_start, opening_arrears, arrears_as_of.
 */
public final class ImportValidator {

    public static final List<String> COLUMNS = List.of("block", "flat_code", "area_sqft", "member_name", "member_email",
            "member_mobile", "relationship", "billing_responsible", "occupancy_start", "opening_arrears", "arrears_as_of");

    private static final Pattern CODE = Pattern.compile(FlatService.CODE_REGEX);
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("dd/MM/uuuu"), DateTimeFormatter.ofPattern("dd-MM-uuuu"));
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999.99");

    /** What the database already holds. */
    public interface Existing {
        boolean flatExists(String blockCode, String flatCode);

        /** True when the email and mobile are registered to two different existing users. */
        boolean identityConflict(String email, String mobile);
    }

    public record RowError(int row, String column, String code, String message, String value) {
    }

    public record ValidRow(int row, String blockCode, String flatCode, BigDecimal areaSqft,
                           String memberName, String email, String mobile, FlatMember.Relationship relationship,
                           boolean billingResponsible, LocalDate occupancyStart,
                           BigDecimal openingArrears, LocalDate arrearsAsOf) {
        public String flatKey() {
            return (blockCode == null ? "" : blockCode) + "|" + flatCode;
        }

        public boolean hasMember() {
            return memberName != null;
        }

        public String identityKey() {
            return email != null ? "e:" + email : "m:" + mobile;
        }
    }

    public record Result(List<ValidRow> rows, List<RowError> errors, List<String> fileErrors, List<String> warnings) {
        public boolean ok() {
            return errors.isEmpty() && fileErrors.isEmpty();
        }

        public int errorRowCount() {
            return (int) errors.stream().map(RowError::row).distinct().count();
        }
    }

    private ImportValidator() {
    }

    public static Result validate(List<String> headers, List<RawRow> raw, Existing existing, LocalDate today) {
        List<RowError> errors = new ArrayList<>();
        List<String> fileErrors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> headerSet = new HashSet<>(headers);
        for (String h : headers) {
            if (!h.isEmpty() && !COLUMNS.contains(h)) {
                fileErrors.add("UNKNOWN_COLUMN:" + h);
            }
        }
        if (!headerSet.contains("flat_code")) {
            fileErrors.add("MISSING_COLUMN:flat_code");
        }
        if (headers.stream().filter(h -> !h.isEmpty()).distinct().count() != headers.stream().filter(h -> !h.isEmpty()).count()) {
            fileErrors.add("DUPLICATE_COLUMN");
        }
        if (raw.isEmpty()) {
            fileErrors.add("NO_DATA_ROWS");
        }
        if (!fileErrors.isEmpty()) {
            return new Result(List.of(), errors, fileErrors, warnings);
        }

        List<ValidRow> rows = new ArrayList<>();
        for (RawRow r : raw) {
            ValidRow v = validateRow(r, errors, today);
            if (v != null) {
                rows.add(v);
            }
        }

        // ---- cross-row and database rules ----
        Map<String, BigDecimal> areaByFlat = new HashMap<>();
        Map<String, Integer> arrearsRowByFlat = new HashMap<>();
        Map<String, Integer> billingRowByFlat = new HashMap<>();
        Set<String> seenFlatMember = new HashSet<>();
        Map<String, String> mobileByEmail = new HashMap<>();
        Map<String, String> emailByMobile = new HashMap<>();
        Set<String> flatsWithBilling = new HashSet<>();
        Set<String> flatKeys = new HashSet<>();
        Set<String> reportedExisting = new HashSet<>();

        for (ValidRow v : rows) {
            String fk = v.flatKey();
            flatKeys.add(fk);
            if (existing.flatExists(v.blockCode(), v.flatCode()) && reportedExisting.add(fk + "#" + v.row())) {
                errors.add(new RowError(v.row(), "flat_code", "FLAT_ALREADY_EXISTS", "This flat already exists in the society", v.flatCode()));
            }
            if (v.areaSqft() != null) {
                BigDecimal prev = areaByFlat.putIfAbsent(fk, v.areaSqft());
                if (prev != null && prev.compareTo(v.areaSqft()) != 0) {
                    errors.add(new RowError(v.row(), "area_sqft", "CONFLICTING_FLAT_DATA", "Area differs from an earlier row for the same flat",
                            v.areaSqft().toPlainString()));
                }
            }
            if (v.openingArrears() != null && v.openingArrears().signum() > 0) {
                Integer prev = arrearsRowByFlat.putIfAbsent(fk, v.row());
                if (prev != null) {
                    errors.add(new RowError(v.row(), "opening_arrears", "DUPLICATE_ARREARS",
                            "Opening arrears already given for this flat on row " + prev, v.openingArrears().toPlainString()));
                }
            }
            String rowKey = fk + "|" + (v.hasMember() ? v.identityKey() : "-");
            if (!seenFlatMember.add(rowKey)) {
                errors.add(new RowError(v.row(), "flat_code", "DUPLICATE_ROW", "Duplicate of an earlier row", v.flatCode()));
            }
            if (v.hasMember()) {
                if (v.billingResponsible()) {
                    Integer prev = billingRowByFlat.putIfAbsent(fk, v.row());
                    if (prev != null) {
                        errors.add(new RowError(v.row(), "billing_responsible", "MULTIPLE_BILLING_RESPONSIBLE",
                                "Only one billing-responsible member per flat (see row " + prev + ")", "yes"));
                    }
                    flatsWithBilling.add(fk);
                }
                if (v.email() != null && v.mobile() != null) {
                    String m = mobileByEmail.putIfAbsent(v.email(), v.mobile());
                    String e = emailByMobile.putIfAbsent(v.mobile(), v.email());
                    if ((m != null && !m.equals(v.mobile())) || (e != null && !e.equals(v.email()))) {
                        errors.add(new RowError(v.row(), "member_mobile", "IDENTITY_CONFLICT",
                                "The same email or mobile appears with different partners in this file", null));
                    } else if (existing.identityConflict(v.email(), v.mobile())) {
                        errors.add(new RowError(v.row(), "member_mobile", "IDENTITY_CONFLICT",
                                "Email and mobile belong to different registered people", null));
                    }
                }
            }
        }
        long withoutBilling = flatKeys.stream().filter(k -> !flatsWithBilling.contains(k)).count();
        if (withoutBilling > 0) {
            warnings.add("FLATS_WITHOUT_BILLING_RESPONSIBLE:" + withoutBilling);
        }
        errors.sort((a, b) -> a.row() != b.row() ? Integer.compare(a.row(), b.row()) : a.column().compareTo(b.column()));
        return new Result(rows, errors, fileErrors, warnings);
    }

    private static ValidRow validateRow(RawRow r, List<RowError> errors, LocalDate today) {
        int before = errors.size();
        int n = r.rowNumber();

        String block = upper(r.get("block"));
        if (block != null && !CODE.matcher(block).matches()) {
            errors.add(new RowError(n, "block", "INVALID_CODE", "Block code may use letters, digits, '/' and '-' (max 20)", block));
        }
        String flat = upper(r.get("flat_code"));
        if (flat == null) {
            errors.add(new RowError(n, "flat_code", "REQUIRED", "Flat code is required", null));
        } else if (!CODE.matcher(flat).matches()) {
            errors.add(new RowError(n, "flat_code", "INVALID_CODE", "Flat code may use letters, digits, '/' and '-' (max 20)", flat));
        }
        BigDecimal area = decimal(r, "area_sqft", errors, false);
        if (area != null && area.signum() <= 0) {
            errors.add(new RowError(n, "area_sqft", "MUST_BE_POSITIVE", "Area must be greater than zero", area.toPlainString()));
        }

        String name = r.get("member_name");
        String rawEmail = r.get("member_email");
        String rawMobile = r.get("member_mobile");
        String email = null;
        String mobile = null;
        boolean anyMember = name != null || rawEmail != null || rawMobile != null;
        FlatMember.Relationship relationship = null;
        boolean billing = false;
        LocalDate start = null;
        if (anyMember) {
            if (name == null) {
                errors.add(new RowError(n, "member_name", "REQUIRED", "Member name is required when email or mobile is given", null));
            } else if (name.length() > 200) {
                errors.add(new RowError(n, "member_name", "TOO_LONG", "Name is longer than 200 characters", null));
            }
            if (rawEmail != null) {
                email = Identifiers.normalizeEmail(rawEmail).orElse(null);
                if (email == null) {
                    errors.add(new RowError(n, "member_email", "INVALID_EMAIL", "Invalid email address", rawEmail));
                }
            }
            if (rawMobile != null) {
                mobile = Identifiers.normalizeMobile(rawMobile).orElse(null);
                if (mobile == null) {
                    errors.add(new RowError(n, "member_mobile", "INVALID_MOBILE", "Invalid Indian mobile number", rawMobile));
                }
            }
            if (rawEmail == null && rawMobile == null) {
                errors.add(new RowError(n, "member_email", "IDENTIFIER_REQUIRED", "Provide an email or mobile for the member", null));
            }
            String rel = r.get("relationship");
            try {
                relationship = rel == null ? FlatMember.Relationship.OWNER : FlatMember.Relationship.valueOf(rel.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                errors.add(new RowError(n, "relationship", "INVALID_VALUE", "Use OWNER, TENANT or FAMILY", rel));
            }
            billing = bool(r, "billing_responsible", errors);
            start = date(r, "occupancy_start", errors);
            if (start == null) {
                start = today;
            }
        } else if (r.get("relationship") != null || r.get("billing_responsible") != null || r.get("occupancy_start") != null) {
            errors.add(new RowError(n, "member_name", "REQUIRED", "Member details are required for occupancy columns", null));
        }

        BigDecimal arrears = decimal(r, "opening_arrears", errors, true);
        LocalDate asOf = date(r, "arrears_as_of", errors);
        if (arrears != null && arrears.signum() < 0) {
            errors.add(new RowError(n, "opening_arrears", "MUST_NOT_BE_NEGATIVE",
                    "Arrears cannot be negative; record advances separately", arrears.toPlainString()));
        }
        if (arrears != null && arrears.signum() > 0 && asOf == null && r.get("arrears_as_of") == null) {
            errors.add(new RowError(n, "arrears_as_of", "REQUIRED", "Arrears date is required when arrears are given", null));
        }
        if (asOf != null && asOf.isAfter(today)) {
            errors.add(new RowError(n, "arrears_as_of", "DATE_IN_FUTURE", "Arrears date cannot be in the future", asOf.toString()));
        }

        if (errors.size() > before) {
            return null;
        }
        return new ValidRow(n, block, flat, area, name, email, mobile, relationship, billing, start,
                arrears == null || arrears.signum() == 0 ? null : arrears, asOf);
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    private static BigDecimal decimal(RawRow r, String col, List<RowError> errors, boolean money) {
        String v = r.get(col);
        if (v == null) {
            return null;
        }
        String cleaned = v.replace(",", "").replace("₹", "").trim();
        try {
            BigDecimal d = new BigDecimal(cleaned);
            if (d.scale() > 2) {
                errors.add(new RowError(r.rowNumber(), col, "TOO_MANY_DECIMALS", "At most 2 decimal places", v));
                return null;
            }
            if (d.abs().compareTo(MAX_AMOUNT) > 0) {
                errors.add(new RowError(r.rowNumber(), col, "OUT_OF_RANGE", "Value is too large", v));
                return null;
            }
            return money ? d.setScale(2) : d;
        } catch (NumberFormatException e) {
            errors.add(new RowError(r.rowNumber(), col, "INVALID_NUMBER", "Not a valid number", v));
            return null;
        }
    }

    private static boolean bool(RawRow r, String col, List<RowError> errors) {
        String v = r.get(col);
        if (v == null) {
            return false;
        }
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "yes", "y", "true", "1" -> true;
            case "no", "n", "false", "0" -> false;
            default -> {
                errors.add(new RowError(r.rowNumber(), col, "INVALID_VALUE", "Use yes or no", v));
                yield false;
            }
        };
    }

    private static LocalDate date(RawRow r, String col, List<RowError> errors) {
        String v = r.get(col);
        if (v == null) {
            return null;
        }
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(v, f);
            } catch (DateTimeParseException ignored) {
                // try next
            }
        }
        errors.add(new RowError(r.rowNumber(), col, "INVALID_DATE", "Use YYYY-MM-DD or DD/MM/YYYY", v));
        return null;
    }
}
