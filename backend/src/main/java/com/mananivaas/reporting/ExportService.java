package com.mananivaas.reporting;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.billing.DuesService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.CsvSafe;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer;
import com.mananivaas.statements.StatementDocuments.Document;

/**
 * Staff exports (spec §2 "Exports"): society-wide dues and expenses as CSV (formula-injection escaped,
 * UTF-8 with BOM) or PDF (embedded Telugu-capable fonts). Each states society, scope, generation time,
 * currency and report version. Audited, since they contain resident names.
 */
@Service
public class ExportService {
    public static final String VERSION = "export-v1";
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final TenantAccess access;
    private final DuesService dues;
    private final JdbcTemplate jdbc;
    private final com.mananivaas.audit.AuditService audit;
    private final Clock clock;

    public ExportService(TenantAccess access, DuesService dues, JdbcTemplate jdbc, com.mananivaas.audit.AuditService audit, Clock clock) {
        this.access = access;
        this.dues = dues;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public Document dues(UUID apartmentId, String format, String locale) {
        access.require(apartmentId, Permission.EXPORT);
        List<DuesService.DueRow> rows = new ArrayList<>();
        DuesService.DuesResponse first = null;
        for (int page = 0; page < 1000; page++) {
            DuesService.DuesResponse r = dues.dues(apartmentId, null, null, page, 100);
            if (first == null) {
                first = r;
            }
            rows.addAll(r.page().items());
            if (page + 1 >= r.page().totalPages()) {
                break;
            }
        }
        boolean te = "te-IN".equals(locale);
        String society = society(apartmentId);
        Instant now = clock.instant();
        String scope = "All flats, as at " + stamp(now);
        audit.record(apartmentId, "EXPORT_CREATED", "EXPORT", apartmentId, Map.of("report", "dues", "format", fmt(format), "rows", rows.size()));
        if ("csv".equalsIgnoreCase(format)) {
            StringBuilder sb = meta("Dues", society, scope, now);
            sb.append(CsvSafe.row("Flat", "Billing responsible", "Current due", "Arrears", "Outstanding", "Advance credit", "Oldest due date",
                    "Age (days)", "Status"));
            for (DuesService.DueRow d : rows) {
                sb.append(CsvSafe.row(d.flatLabel(), d.responsibleName(), d.currentDue().toPlainString(), d.arrears().toPlainString(),
                        d.outstanding().toPlainString(), d.advanceCredit().toPlainString(), d.oldestDueDate(), d.ageDays(), d.status().name()));
            }
            sb.append(CsvSafe.row("Total outstanding", "", "", "", first.totalOutstanding().toPlainString()));
            return csv("dues-" + LocalDate.now(clock.withZone(IST)), sb);
        }
        String title = te ? "బాకీల నివేదిక" : "Dues report";
        try (ReportPdf pdf = new ReportPdf(title, List.of(society, scope, "INR (₹) · " + VERSION), society + " · " + title + " · " + stamp(now))) {
            List<String[]> table = new ArrayList<>();
            for (DuesService.DueRow d : rows) {
                table.add(new String[]{d.flatLabel(), d.responsibleName() == null ? "—" : d.responsibleName(), inr(d.currentDue()), inr(d.arrears()),
                        inr(d.outstanding()), d.status().name()});
            }
            pdf.table(te ? new String[]{"ఫ్లాట్", "బాధ్యులు", "ప్రస్తుత బాకీ", "బకాయిలు", "మొత్తం బాకీ", "స్థితి"}
                            : new String[]{"Flat", "Responsible", "Current", "Arrears", "Outstanding", "Status"},
                    new float[]{0.12f, 0.28f, 0.15f, 0.15f, 0.16f, 0.14f}, new boolean[]{false, false, true, true, true, false}, table);
            pdf.kv(te ? "మొత్తం బాకీ" : "Total outstanding", inr(first.totalOutstanding()), true);
            return new Document("dues-" + LocalDate.now(clock.withZone(IST)) + "-" + (te ? "te-IN" : "en-IN") + ".pdf", "application/pdf", pdf.finish());
        }
    }

    @Transactional
    public Document expenses(UUID apartmentId, LocalDate from, LocalDate to, String format, String locale) {
        access.require(apartmentId, Permission.EXPORT);
        if (from == null || to == null || to.isBefore(from) || from.plusYears(2).isBefore(to)) {
            throw ApiException.badRequest("INVALID_RANGE", "Give a date range of at most two years");
        }
        boolean te = "te-IN".equals(locale);
        List<String[]> rows = jdbc.query("""
                SELECT x.number, x.incurred_date, c.label_en, c.label_te, COALESCE(v.name, x.payee_name) AS payee, x.description,
                       x.amount, x.paid_total, x.status, t.litres
                FROM expenses x
                JOIN expense_categories c ON c.apartment_id = x.apartment_id AND c.id = x.category_id
                LEFT JOIN vendors v ON v.apartment_id = x.apartment_id AND v.id = x.vendor_id
                LEFT JOIN tanker_deliveries t ON t.apartment_id = x.apartment_id AND t.expense_id = x.id
                WHERE x.apartment_id = ? AND x.incurred_date BETWEEN ? AND ? AND x.status <> 'VOIDED'
                ORDER BY x.incurred_date, x.number
                """, (rs, i) -> new String[]{rs.getString("number"), rs.getDate("incurred_date").toLocalDate().toString(),
                rs.getString(te ? "label_te" : "label_en"), rs.getString("payee"), rs.getString("description"),
                rs.getBigDecimal("amount").toPlainString(), rs.getBigDecimal("paid_total").toPlainString(), rs.getString("status"),
                rs.getObject("litres") == null ? "" : rs.getString("litres")}, apartmentId, from, to);
        String society = society(apartmentId);
        Instant now = clock.instant();
        String scope = "Expenses dated " + from + " to " + to + " (voided excluded)";
        audit.record(apartmentId, "EXPORT_CREATED", "EXPORT", apartmentId, Map.of("report", "expenses", "format", fmt(format), "rows", rows.size()));
        if ("csv".equalsIgnoreCase(format)) {
            StringBuilder sb = meta("Expenses", society, scope, now);
            sb.append(CsvSafe.row("Expense no.", "Date", "Category", "Payee", "Description", "Amount", "Paid", "Status", "Litres"));
            rows.forEach(r -> sb.append(CsvSafe.row((Object[]) r)));
            return csv("expenses-" + from + "-to-" + to, sb);
        }
        String title = te ? "ఖర్చుల నివేదిక" : "Expenses report";
        try (ReportPdf pdf = new ReportPdf(title, List.of(society, scope, "INR (₹) · " + VERSION), society + " · " + title + " · " + stamp(now))) {
            List<String[]> table = rows.stream().map(r -> new String[]{r[1], r[0], r[2], r[3], r[4], inr(new BigDecimal(r[5])), r[7]}).toList();
            pdf.table(te ? new String[]{"తేదీ", "సంఖ్య", "వర్గం", "చెల్లింపుదారు", "వివరణ", "మొత్తం", "స్థితి"}
                            : new String[]{"Date", "No.", "Category", "Payee", "Description", "Amount", "Status"},
                    new float[]{0.12f, 0.11f, 0.15f, 0.16f, 0.22f, 0.13f, 0.11f}, new boolean[]{false, false, false, false, false, true, false}, table);
            return new Document("expenses-" + from + "-to-" + to + "-" + (te ? "te-IN" : "en-IN") + ".pdf", "application/pdf", pdf.finish());
        }
    }

    private StringBuilder meta(String report, String society, String scope, Instant now) {
        StringBuilder sb = new StringBuilder();
        sb.append(CsvSafe.row("Report", report));
        sb.append(CsvSafe.row("Society", society));
        sb.append(CsvSafe.row("Scope", scope));
        sb.append(CsvSafe.row("Generated at", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(IST))));
        sb.append(CsvSafe.row("Currency", "INR"));
        sb.append(CsvSafe.row("Report version", VERSION));
        sb.append("\r\n");
        return sb;
    }

    private static Document csv(String base, StringBuilder sb) {
        return new Document(base + ".csv", "text/csv; charset=UTF-8", ("﻿" + sb).getBytes(StandardCharsets.UTF_8));
    }

    private String society(UUID apartmentId) {
        return jdbc.queryForObject("SELECT name FROM apartments WHERE id = ?", String.class, apartmentId);
    }

    private static String stamp(Instant now) {
        return DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'IST'", Locale.ENGLISH).format(now.atZone(IST));
    }

    private static String fmt(String format) {
        return "csv".equalsIgnoreCase(format) ? "csv" : "pdf";
    }

    private static String inr(BigDecimal v) {
        return ReceiptPdfRenderer.inr(v);
    }
}
