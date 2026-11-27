package com.mananivaas.imports;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import com.mananivaas.imports.ImportValidator;
import com.mananivaas.imports.RawRow;

class ImportValidatorTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    private static final List<String> HEADERS = ImportValidator.COLUMNS;

    private static final ImportValidator.Existing EMPTY = new ImportValidator.Existing() {
        public boolean flatExists(String b, String f) {
            return false;
        }

        public boolean identityConflict(String e, String m) {
            return false;
        }
    };

    private static RawRow row(int n, String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return new RawRow(n, m);
    }

    private static List<String> codes(ImportValidator.Result r) {
        return r.errors().stream().map(ImportValidator.RowError::code).toList();
    }

    @Test
    void acceptsValidRowsAndNormalizes() {
        var r = ImportValidator.validate(HEADERS, List.of(
                row(2, "block", "a", "flat_code", "101", "area_sqft", "1,200.50", "member_name", "Ravi",
                        "member_email", "Ravi@Example.com", "member_mobile", "98765 43210", "billing_responsible", "yes",
                        "opening_arrears", "₹5,000", "arrears_as_of", "31/10/2026"),
                row(3, "block", "A", "flat_code", "102")), EMPTY, TODAY);
        assertThat(r.ok()).isTrue();
        var v = r.rows().get(0);
        assertThat(v.blockCode()).isEqualTo("A");
        assertThat(v.email()).isEqualTo("ravi@example.com");
        assertThat(v.mobile()).isEqualTo("+919876543210");
        assertThat(v.areaSqft()).isEqualByComparingTo("1200.50");
        assertThat(v.openingArrears()).isEqualByComparingTo(new BigDecimal("5000.00"));
        assertThat(v.arrearsAsOf()).isEqualTo(LocalDate.of(2026, 10, 31));
        assertThat(v.occupancyStart()).isEqualTo(TODAY);
        assertThat(r.warnings()).containsExactly("FLATS_WITHOUT_BILLING_RESPONSIBLE:1");
    }

    @Test
    void reportsRowLevelErrors() {
        var r = ImportValidator.validate(HEADERS, List.of(
                row(2, "flat_code", ""),
                row(3, "flat_code", "1 01"),
                row(4, "flat_code", "103", "area_sqft", "-5"),
                row(5, "flat_code", "104", "member_name", "X", "member_email", "bad"),
                row(6, "flat_code", "105", "member_email", "x@y.com"),
                row(7, "flat_code", "106", "opening_arrears", "100.555"),
                row(8, "flat_code", "107", "opening_arrears", "100"),
                row(9, "flat_code", "108", "member_name", "Y", "member_mobile", "9876543210", "relationship", "LANDLORD"),
                row(10, "flat_code", "109", "opening_arrears", "100", "arrears_as_of", "2027-01-01"),
                row(11, "flat_code", "110", "opening_arrears", "-1", "arrears_as_of", "2026-01-01")), EMPTY, TODAY);
        assertThat(r.ok()).isFalse();
        assertThat(codes(r)).contains("REQUIRED", "INVALID_CODE", "MUST_BE_POSITIVE", "INVALID_EMAIL", "TOO_MANY_DECIMALS",
                "INVALID_VALUE", "DATE_IN_FUTURE", "MUST_NOT_BE_NEGATIVE");
        assertThat(r.errorRowCount()).isEqualTo(10);
        assertThat(r.errors()).allSatisfy(e -> assertThat(e.row()).isBetween(2, 11));
    }

    @Test
    void detectsDuplicatesAndConflictsAcrossRows() {
        var r = ImportValidator.validate(HEADERS, List.of(
                row(2, "flat_code", "101", "area_sqft", "1000", "member_name", "A", "member_email", "a@x.com",
                        "billing_responsible", "yes", "opening_arrears", "10", "arrears_as_of", "2026-10-01"),
                row(3, "flat_code", "101", "area_sqft", "1100"),
                row(4, "flat_code", "101", "member_name", "A again", "member_email", "a@x.com"),
                row(5, "flat_code", "101", "member_name", "B", "member_email", "b@x.com", "billing_responsible", "yes"),
                row(6, "flat_code", "101", "opening_arrears", "20", "arrears_as_of", "2026-10-01")), EMPTY, TODAY);
        assertThat(codes(r)).contains("CONFLICTING_FLAT_DATA", "DUPLICATE_ROW", "MULTIPLE_BILLING_RESPONSIBLE", "DUPLICATE_ARREARS");
    }

    @Test
    void detectsIdentityConflictsInFileAndDatabase() {
        var inFile = ImportValidator.validate(HEADERS, List.of(
                row(2, "flat_code", "101", "member_name", "A", "member_email", "a@x.com", "member_mobile", "9876543210"),
                row(3, "flat_code", "102", "member_name", "A", "member_email", "a@x.com", "member_mobile", "9876543211")), EMPTY, TODAY);
        assertThat(codes(inFile)).containsExactly("IDENTITY_CONFLICT");

        ImportValidator.Existing db = new ImportValidator.Existing() {
            public boolean flatExists(String b, String f) {
                return "101".equals(f);
            }

            public boolean identityConflict(String e, String m) {
                return true;
            }
        };
        var vsDb = ImportValidator.validate(HEADERS, List.of(
                row(2, "flat_code", "101"),
                row(3, "flat_code", "102", "member_name", "A", "member_email", "a@x.com", "member_mobile", "9876543210")), db, TODAY);
        assertThat(codes(vsDb)).containsExactlyInAnyOrder("FLAT_ALREADY_EXISTS", "IDENTITY_CONFLICT");
    }

    @Test
    void rejectsUnknownAndMissingColumns() {
        var r = ImportValidator.validate(List.of("flat", "owner"), List.of(row(2, "flat", "1")), EMPTY, TODAY);
        assertThat(r.fileErrors()).contains("UNKNOWN_COLUMN:flat", "UNKNOWN_COLUMN:owner", "MISSING_COLUMN:flat_code");
        assertThat(r.ok()).isFalse();
    }

    @Test
    void fiftyFlatFixtureIsValid() {
        List<RawRow> rows = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            rows.add(row(i + 1, "block", i <= 25 ? "A" : "B", "flat_code", String.valueOf(100 + i),
                    "member_name", "Demo Resident " + i, "member_email", "r" + i + "@demo.test", "billing_responsible", "yes"));
        }
        var r = ImportValidator.validate(HEADERS, rows, EMPTY, TODAY);
        assertThat(r.ok()).isTrue();
        assertThat(r.rows()).hasSize(50);
        assertThat(r.rows().stream().map(ImportValidator.ValidRow::flatKey).distinct().count()).isEqualTo(50);
        assertThat(Set.copyOf(r.warnings())).isEmpty();
    }
}
