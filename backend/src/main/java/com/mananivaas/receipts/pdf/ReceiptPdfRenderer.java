package com.mananivaas.receipts.pdf;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/**
 * Bilingual (en-IN / te-IN) A5 receipt. Content comes only from database records; the status banner
 * marks reversed and refunded receipts clearly (spec §2). Telugu labels are drafts pending
 * native-speaker review (spec §9).
 */
public final class ReceiptPdfRenderer {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Color INK = new Color(0x1f, 0x29, 0x37);
    private static final Color MUTED = new Color(0x4b, 0x55, 0x63);
    private static final Color RULE = new Color(0xd1, 0xd5, 0xdb);
    private static final Color DANGER = new Color(0xb9, 0x1c, 0x1c);
    private static final Color WARN = new Color(0x92, 0x40, 0x0e);

    public enum Status { ISSUED, PARTIALLY_REFUNDED, REVERSED }

    public record Line(String invoiceNumber, String invoiceType, LocalDate period, BigDecimal amount) {
    }

    public record ReceiptDocument(String societyName, String receiptNo, Instant issuedAt, String flatLabel, String paymentNumber,
                                  BigDecimal amount, BigDecimal refunded, String method, String reference, LocalDate paidOn,
                                  List<Line> lines, BigDecimal advanceCredit, Status status) {
    }

    private static final Map<String, String[]> LABELS = Map.ofEntries(
            Map.entry("title", new String[]{"Payment receipt", "చెల్లింపు రసీదు"}),
            Map.entry("receiptNo", new String[]{"Receipt no.", "రసీదు సంఖ్య"}),
            Map.entry("issued", new String[]{"Issued on", "జారీ తేదీ"}),
            Map.entry("paidOn", new String[]{"Paid on", "చెల్లించిన తేదీ"}),
            Map.entry("flat", new String[]{"Flat", "ఫ్లాట్"}),
            Map.entry("payment", new String[]{"Payment no.", "చెల్లింపు సంఖ్య"}),
            Map.entry("amount", new String[]{"Amount received", "అందిన మొత్తం"}),
            Map.entry("method", new String[]{"Method", "చెల్లింపు విధానం"}),
            Map.entry("reference", new String[]{"Reference", "రిఫరెన్స్"}),
            Map.entry("appliedTo", new String[]{"Applied to", "జమ చేసినవి"}),
            Map.entry("advance", new String[]{"Advance credit", "ముందస్తు జమ"}),
            Map.entry("refunded", new String[]{"Refunded / reversed", "తిరిగి చెల్లించినది / రద్దు"}),
            Map.entry("bannerReversed", new String[]{"REVERSED — this payment was reversed and is not valid",
                    "రద్దు చేయబడింది — ఈ చెల్లింపు రద్దు చేయబడింది, ఇది చెల్లదు"}),
            Map.entry("bannerPartial", new String[]{"PARTIALLY REFUNDED", "పాక్షికంగా తిరిగి చెల్లించబడింది"}),
            Map.entry("footer1", new String[]{"Computer-generated receipt; no signature required.",
                    "ఇది కంప్యూటర్ ద్వారా రూపొందించిన రసీదు; సంతకం అవసరం లేదు."}),
            Map.entry("footer2", new String[]{"Confirms money received by the society. Not a tax invoice.",
                    "సొసైటీకి డబ్బు అందినట్లు నిర్ధారిస్తుంది. ఇది పన్ను ఇన్‌వాయిస్ కాదు."}),
            Map.entry("footer3", new String[]{"Verify it in the app using the receipt number.",
                    "రసీదు సంఖ్యతో యాప్‌లో దీన్ని ధృవీకరించండి."}),
            Map.entry("generated", new String[]{"Generated", "రూపొందించిన సమయం"}),
            Map.entry("CASH", new String[]{"Cash", "నగదు"}),
            Map.entry("UPI", new String[]{"UPI", "UPI"}),
            Map.entry("BANK_TRANSFER", new String[]{"Bank transfer", "బ్యాంక్ బదిలీ"}),
            Map.entry("CHEQUE", new String[]{"Cheque", "చెక్కు"}),
            Map.entry("ONLINE", new String[]{"Online payment", "ఆన్‌లైన్ చెల్లింపు"}),
            Map.entry("MAINTENANCE", new String[]{"Maintenance", "నిర్వహణ రుసుము"}),
            Map.entry("ARREARS", new String[]{"Arrears", "బకాయిలు"}));

    private ReceiptPdfRenderer() {
    }

    public static byte[] render(ReceiptDocument r, String locale, Instant generatedAt) {
        boolean te = "te-IN".equals(locale);
        Locale loc = te ? Locale.forLanguageTag("te-IN") : Locale.forLanguageTag("en-IN");
        DateTimeFormatter date = DateTimeFormatter.ofPattern("d MMM yyyy", loc);
        DateTimeFormatter month = DateTimeFormatter.ofPattern("MMM yyyy", loc);
        DateTimeFormatter stamp = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'IST'", loc);
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setTitle(label("title", te) + " " + r.receiptNo());
            info.setCreator("MyApartment");
            PDPage page = new PDPage(PDRectangle.A5);
            doc.addPage(page);
            ShapedTextWriter text = new ShapedTextWriter(doc);
            float w = page.getMediaBox().getWidth();
            float left = 36;
            float right = w - 36;
            float y = page.getMediaBox().getHeight() - 44;
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(INK);
                text.draw(cs, r.societyName(), left, y, 15, true);
                y -= 22;
                cs.setNonStrokingColor(MUTED);
                text.draw(cs, label("title", te), left, y, 12, true);
                y -= 12;
                rule(cs, left, right, y);
                y -= 20;

                if (r.status() != Status.ISSUED) {
                    boolean reversed = r.status() == Status.REVERSED;
                    cs.setNonStrokingColor(reversed ? DANGER : WARN);
                    String banner = label(reversed ? "bannerReversed" : "bannerPartial", te);
                    y = wrap(cs, text, banner, left, y, right - left, 11, true);
                    y -= 8;
                }

                List<String[]> rows = new ArrayList<>();
                rows.add(new String[]{label("receiptNo", te), r.receiptNo()});
                rows.add(new String[]{label("issued", te), date.format(r.issuedAt().atZone(IST))});
                rows.add(new String[]{label("paidOn", te), date.format(r.paidOn())});
                rows.add(new String[]{label("flat", te), r.flatLabel()});
                rows.add(new String[]{label("payment", te), r.paymentNumber()});
                rows.add(new String[]{label("method", te), label(r.method(), te)});
                if (r.reference() != null) {
                    rows.add(new String[]{label("reference", te), r.reference()});
                }
                for (String[] row : rows) {
                    cs.setNonStrokingColor(MUTED);
                    text.draw(cs, row[0], left, y, 9.5f, false);
                    cs.setNonStrokingColor(INK);
                    text.draw(cs, row[1], left + 130, y, 10, false);
                    y -= 17;
                }
                y -= 4;
                cs.setNonStrokingColor(MUTED);
                text.draw(cs, label("amount", te), left, y, 10, true);
                cs.setNonStrokingColor(INK);
                String amount = inr(r.amount());
                text.draw(cs, amount, right - text.width(amount, 16, true), y - 2, 16, true);
                y -= 22;
                rule(cs, left, right, y);
                y -= 18;

                if (!r.lines().isEmpty() || r.advanceCredit().signum() > 0) {
                    cs.setNonStrokingColor(MUTED);
                    text.draw(cs, label("appliedTo", te), left, y, 9.5f, true);
                    y -= 16;
                    for (Line l : r.lines()) {
                        cs.setNonStrokingColor(INK);
                        String what = l.invoiceNumber() + " · " + label(l.invoiceType(), te) + " · " + month.format(l.period());
                        text.draw(cs, what, left, y, 9.5f, false);
                        String a = inr(l.amount());
                        text.draw(cs, a, right - text.width(a, 9.5f, false), y, 9.5f, false);
                        y -= 15;
                    }
                    if (r.advanceCredit().signum() > 0) {
                        cs.setNonStrokingColor(INK);
                        text.draw(cs, label("advance", te), left, y, 9.5f, false);
                        String a = inr(r.advanceCredit());
                        text.draw(cs, a, right - text.width(a, 9.5f, false), y, 9.5f, false);
                        y -= 15;
                    }
                }
                if (r.refunded().signum() > 0) {
                    cs.setNonStrokingColor(DANGER);
                    text.draw(cs, label("refunded", te), left, y, 9.5f, true);
                    String a = "− " + inr(r.refunded());
                    text.draw(cs, a, right - text.width(a, 9.5f, true), y, 9.5f, true);
                    y -= 15;
                }

                float fy = 70;
                rule(cs, left, right, fy + 14);
                cs.setNonStrokingColor(MUTED);
                for (String key : List.of("footer1", "footer2", "footer3")) {
                    text.draw(cs, label(key, te), left, fy, 8, false);
                    fy -= 12;
                }
                text.draw(cs, label("generated", te) + ": " + stamp.format(generatedAt.atZone(IST)), left, fy, 8, false);
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** ₹ with Indian digit grouping, e.g. ₹1,25,000.00. Formatting only; no arithmetic on money. */
    public static String inr(BigDecimal value) {
        BigDecimal v = value.setScale(2, RoundingMode.UNNECESSARY);
        boolean negative = v.signum() < 0;
        String plain = v.abs().toPlainString();
        String whole = plain.substring(0, plain.indexOf('.'));
        String fraction = plain.substring(plain.indexOf('.'));
        StringBuilder grouped = new StringBuilder();
        int n = whole.length();
        if (n <= 3) {
            grouped.append(whole);
        } else {
            String head = whole.substring(0, n - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) {
                    grouped.append(',');
                }
                grouped.append(head.charAt(i));
            }
            grouped.append(',').append(whole, n - 3, n);
        }
        return (negative ? "-" : "") + "₹" + grouped + fraction;
    }

    private static String label(String key, boolean te) {
        String[] v = LABELS.get(key);
        return v == null ? key : v[te ? 1 : 0];
    }

    private static void rule(PDPageContentStream cs, float left, float right, float y) throws IOException {
        cs.setStrokingColor(RULE);
        cs.setLineWidth(0.6f);
        cs.moveTo(left, y);
        cs.lineTo(right, y);
        cs.stroke();
    }

    /** Greedy word wrap; returns the y below the last line. */
    private static float wrap(PDPageContentStream cs, ShapedTextWriter text, String s, float x, float y, float maxWidth,
                              float size, boolean bold) throws IOException {
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (text.width(candidate, size, bold) > maxWidth && !line.isEmpty()) {
                text.draw(cs, line.toString(), x, y, size, bold);
                y -= size + 5;
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(candidate);
            }
        }
        if (!line.isEmpty()) {
            text.draw(cs, line.toString(), x, y, size, bold);
            y -= size + 5;
        }
        return y;
    }
}
