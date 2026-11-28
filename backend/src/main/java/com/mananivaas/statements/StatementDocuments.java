package com.mananivaas.statements;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.mananivaas.common.util.CsvSafe;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer;
import com.mananivaas.reporting.ReportPdf;
import com.mananivaas.statements.StatementCalculator.AccountLine;
import com.mananivaas.statements.StatementCalculator.CategoryLine;
import com.mananivaas.statements.StatementCalculator.ExpenseLine;
import com.mananivaas.statements.StatementCalculator.Snapshot;

/**
 * Statement exports (spec §2): CSV with formula-injection escaping and PDF with embedded Telugu-capable
 * fonts; both state scope, period, version, currency and generation time. Labels in Telugu are drafts
 * pending native review.
 */
public final class StatementDocuments {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    public record Document(String fileName, String contentType, byte[] bytes) {
    }

    private static final Map<String, String[]> L = Map.ofEntries(
            Map.entry("title", new String[]{"Monthly cash statement", "నెలవారీ నగదు నివేదిక"}),
            Map.entry("period", new String[]{"Period", "కాలం"}),
            Map.entry("version", new String[]{"Version", "వెర్షన్"}),
            Map.entry("status", new String[]{"Status", "స్థితి"}),
            Map.entry("generated", new String[]{"Generated", "రూపొందించిన సమయం"}),
            Map.entry("currency", new String[]{"Currency: INR (₹)", "కరెన్సీ: INR (₹)"}),
            Map.entry("summary", new String[]{"Summary (all accounts)", "సారాంశం (అన్ని ఖాతాలు)"}),
            Map.entry("opening", new String[]{"Opening balance", "ప్రారంభ నిల్వ"}),
            Map.entry("collections", new String[]{"Collections received", "వసూళ్లు"}),
            Map.entry("expensesPaid", new String[]{"Expenses paid", "చెల్లించిన ఖర్చులు"}),
            Map.entry("fees", new String[]{"Payment gateway fees", "చెల్లింపు గేట్‌వే రుసుములు"}),
            Map.entry("closing", new String[]{"Closing balance", "ముగింపు నిల్వ"}),
            Map.entry("accounts", new String[]{"Accounts", "ఖాతాలు"}),
            Map.entry("account", new String[]{"Account", "ఖాతా"}),
            Map.entry("inflows", new String[]{"In", "జమ"}),
            Map.entry("outflows", new String[]{"Out", "ఖర్చు"}),
            Map.entry("categories", new String[]{"Expenses by category", "వర్గాల వారీగా ఖర్చులు"}),
            Map.entry("category", new String[]{"Category", "వర్గం"}),
            Map.entry("amount", new String[]{"Amount", "మొత్తం"}),
            Map.entry("expenses", new String[]{"Expenses paid this month", "ఈ నెల చెల్లించిన ఖర్చులు"}),
            Map.entry("date", new String[]{"Date", "తేదీ"}),
            Map.entry("number", new String[]{"No.", "సంఖ్య"}),
            Map.entry("payee", new String[]{"Payee", "చెల్లింపుదారు"}),
            Map.entry("description", new String[]{"Description", "వివరణ"}),
            Map.entry("water", new String[]{"Water tankers", "నీటి ట్యాంకర్లు"}),
            Map.entry("tankers", new String[]{"Tankers", "ట్యాంకర్లు"}),
            Map.entry("litres", new String[]{"Litres", "లీటర్లు"}),
            Map.entry("cost", new String[]{"Total cost", "మొత్తం ఖర్చు"}),
            Map.entry("perLitre", new String[]{"Weighted price per litre", "లీటరుకు సగటు ధర"}),
            Map.entry("disclosures", new String[]{"Not included in the balances above", "పై నిల్వలలో చేర్చనివి"}),
            Map.entry("pendingDues", new String[]{"Pending dues", "బాకీ మొత్తం"}),
            Map.entry("unpaidExpenses", new String[]{"Approved expenses not yet paid", "ఆమోదించిన కానీ చెల్లించని ఖర్చులు"}),
            Map.entry("asAt", new String[]{"as at", "నాటికి"}),
            Map.entry("warnings", new String[]{"Open reconciliation items when locked", "లాక్ చేసినప్పుడు పెండింగ్ సరిపోల్చే అంశాలు"}),
            Map.entry("notStatutory", new String[]{
                    "Cash statement prepared from the society's cashbook. Not a statutory balance sheet or audited accounts.",
                    "సొసైటీ నగదు పుస్తకం నుండి తయారు చేసిన నగదు నివేదిక. ఇది చట్టబద్ధమైన బ్యాలెన్స్ షీట్ లేదా ఆడిట్ చేసిన లెక్కలు కాదు."}),
            Map.entry("LOCKED", new String[]{"Locked (draft for approval)", "లాక్ చేయబడింది (ఆమోదం కోసం)"}),
            Map.entry("PUBLISHED", new String[]{"Published", "ప్రచురించబడింది"}),
            Map.entry("REOPENED", new String[]{"Reopened — superseded", "మళ్లీ తెరవబడింది — భర్తీ చేయబడింది"}),
            Map.entry("BANK", new String[]{"Bank", "బ్యాంక్"}),
            Map.entry("CASH", new String[]{"Cash", "నగదు"}),
            Map.entry("CLEARING", new String[]{"Gateway clearing", "గేట్‌వే క్లియరింగ్"}));

    private StatementDocuments() {
    }

    public static Document pdf(MonthlyStatement s, Snapshot snap, String locale, Instant now) {
        boolean te = "te-IN".equals(locale);
        Locale loc = Locale.forLanguageTag(locale);
        DateTimeFormatter month = DateTimeFormatter.ofPattern("MMMM yyyy", loc);
        DateTimeFormatter day = DateTimeFormatter.ofPattern("d MMM yyyy", loc);
        DateTimeFormatter stamp = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'IST'", loc);
        String footer = snap.societyName() + " · " + l("title", te) + " " + snap.period() + " v" + s.getStatementVersion() + " · "
                + snap.reportVersion() + " · " + l("generated", te) + " " + stamp.format(now.atZone(IST));
        List<String> meta = List.of(snap.societyName(),
                l("period", te) + ": " + month.format(snap.period()) + " (" + day.format(snap.period()) + " – " + day.format(snap.periodEnd()) + ")",
                l("version", te) + ": " + s.getStatementVersion() + " · " + l("status", te) + ": " + l(s.getStatus().name(), te),
                l("currency", te) + " · " + l("generated", te) + ": " + stamp.format(now.atZone(IST)));
        try (ReportPdf pdf = new ReportPdf(l("title", te), meta, footer)) {
            pdf.heading(l("summary", te))
                    .kv(l("opening", te), inr(snap.totals().opening()), false)
                    .kv("+ " + l("collections", te), inr(snap.totals().collections()), false)
                    .kv("− " + l("expensesPaid", te), inr(snap.totals().expensesPaid()), false);
            if (snap.totals().gatewayFees().signum() != 0) {
                pdf.kv("− " + l("fees", te), inr(snap.totals().gatewayFees()), false);
            }
            pdf.kv(l("closing", te), inr(snap.totals().closing()), true);

            List<String[]> acc = new ArrayList<>();
            for (AccountLine a : snap.accounts()) {
                acc.add(new String[]{a.name() + " (" + l(a.type(), te) + ")", inr(a.opening()), inr(a.inflows()), inr(a.outflows()), inr(a.closing())});
            }
            pdf.heading(l("accounts", te)).table(new String[]{l("account", te), l("opening", te), l("inflows", te), l("outflows", te), l("closing", te)},
                    new float[]{0.36f, 0.16f, 0.16f, 0.16f, 0.16f}, new boolean[]{false, true, true, true, true}, acc);

            if (!snap.categories().isEmpty()) {
                List<String[]> cats = new ArrayList<>();
                for (CategoryLine c : snap.categories()) {
                    cats.add(new String[]{te ? c.labelTe() : c.labelEn(), inr(c.amount())});
                }
                pdf.heading(l("categories", te)).table(new String[]{l("category", te), l("amount", te)}, new float[]{0.7f, 0.3f},
                        new boolean[]{false, true}, cats);
            }
            if (snap.water().tankers() > 0) {
                pdf.heading(l("water", te))
                        .kv(l("tankers", te), Long.toString(snap.water().tankers()), false)
                        .kv(l("litres", te), String.format(Locale.ROOT, "%,d", snap.water().litres()), false)
                        .kv(l("cost", te), inr(snap.water().totalCost()), false)
                        .kv(l("perLitre", te), "₹" + snap.water().pricePerLitre().toPlainString(), false);
            }
            if (!snap.expenses().isEmpty()) {
                List<String[]> rows = new ArrayList<>();
                for (ExpenseLine e : snap.expenses()) {
                    rows.add(new String[]{day.format(e.incurredDate()), e.number(), te ? e.labelTe() : e.labelEn(), e.payee(), e.description(),
                            inr(e.paidInPeriod())});
                }
                pdf.heading(l("expenses", te)).table(new String[]{l("date", te), l("number", te), l("category", te), l("payee", te),
                                l("description", te), l("amount", te)}, new float[]{0.13f, 0.12f, 0.17f, 0.17f, 0.25f, 0.16f},
                        new boolean[]{false, false, false, false, false, true}, rows);
            }
            pdf.heading(l("disclosures", te))
                    .kv(l("pendingDues", te), inr(snap.disclosures().pendingDues()), false)
                    .kv(l("unpaidExpenses", te), inr(snap.disclosures().approvedUnpaidExpenses()), false)
                    .note(l("asAt", te) + " " + stamp.format(snap.disclosures().asAt().atZone(IST)), false);
            if (!snap.warnings().isEmpty()) {
                pdf.heading(l("warnings", te)).note(String.join(", ", snap.warnings()), true);
            }
            pdf.note(l("notStatutory", te), false);
            return new Document(fileName(snap, s, locale, "pdf"), "application/pdf", pdf.finish());
        }
    }

    public static Document csv(MonthlyStatement s, Snapshot snap, Instant now) {
        StringBuilder sb = new StringBuilder();
        sb.append(CsvSafe.row("Report", "Monthly cash statement"));
        sb.append(CsvSafe.row("Society", snap.societyName()));
        sb.append(CsvSafe.row("Scope", "Period " + snap.period() + " to " + snap.periodEnd()));
        sb.append(CsvSafe.row("Statement version", s.getStatementVersion(), s.getStatus().name()));
        sb.append(CsvSafe.row("Generated at", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.atZone(IST))));
        sb.append(CsvSafe.row("Currency", "INR"));
        sb.append(CsvSafe.row("Report version", snap.reportVersion()));
        sb.append("\r\n");
        sb.append(CsvSafe.row("Section", "Item", "Amount"));
        sb.append(CsvSafe.row("Summary", "Opening balance", snap.totals().opening().toPlainString()));
        sb.append(CsvSafe.row("Summary", "Collections received", snap.totals().collections().toPlainString()));
        sb.append(CsvSafe.row("Summary", "Expenses paid", snap.totals().expensesPaid().toPlainString()));
        sb.append(CsvSafe.row("Summary", "Payment gateway fees", snap.totals().gatewayFees().toPlainString()));
        sb.append(CsvSafe.row("Summary", "Closing balance", snap.totals().closing().toPlainString()));
        for (AccountLine a : snap.accounts()) {
            sb.append(CsvSafe.row("Account opening", a.name(), a.opening().toPlainString()));
            sb.append(CsvSafe.row("Account in", a.name(), a.inflows().toPlainString()));
            sb.append(CsvSafe.row("Account out", a.name(), a.outflows().toPlainString()));
            sb.append(CsvSafe.row("Account closing", a.name(), a.closing().toPlainString()));
        }
        for (CategoryLine c : snap.categories()) {
            sb.append(CsvSafe.row("Category", c.labelEn(), c.amount().toPlainString()));
        }
        sb.append(CsvSafe.row("Disclosure", "Pending dues (not in balances)", snap.disclosures().pendingDues().toPlainString()));
        sb.append(CsvSafe.row("Disclosure", "Approved expenses not yet paid", snap.disclosures().approvedUnpaidExpenses().toPlainString()));
        sb.append("\r\n");
        sb.append(CsvSafe.row("Expense date", "Expense no.", "Category", "Payee", "Description", "Paid this month", "Litres"));
        for (ExpenseLine e : snap.expenses()) {
            sb.append(CsvSafe.row(e.incurredDate(), e.number(), e.labelEn(), e.payee(), e.description(), e.paidInPeriod().toPlainString(),
                    e.litres()));
        }
        // UTF-8 BOM so spreadsheet apps open Telugu/₹ correctly.
        byte[] body = ("﻿" + sb).getBytes(StandardCharsets.UTF_8);
        return new Document(fileName(snap, s, "en-IN", "csv"), "text/csv; charset=UTF-8", body);
    }

    private static String fileName(Snapshot snap, MonthlyStatement s, String locale, String ext) {
        return "statement-" + snap.period().toString().substring(0, 7) + "-v" + s.getStatementVersion()
                + ("pdf".equals(ext) ? "-" + locale : "") + "." + ext;
    }

    private static String inr(BigDecimal v) {
        return ReceiptPdfRenderer.inr(v);
    }

    private static String l(String key, boolean te) {
        String[] v = L.get(key);
        return v == null ? key : v[te ? 1 : 0];
    }
}
