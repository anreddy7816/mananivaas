package com.mananivaas.reporting;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import com.mananivaas.receipts.pdf.ShapedTextWriter;

/**
 * Minimal paginated A4 report (headings, key/value lines, tables) for statements and exports. Text is
 * shaped with {@link ShapedTextWriter}, so Telugu renders correctly with the embedded Noto fonts.
 * Every page carries the report title, scope, generation time and version in its footer (spec §2 exports).
 */
public final class ReportPdf implements AutoCloseable {
    private static final float MARGIN = 40;
    private static final float BOTTOM = 56;
    private static final Color INK = new Color(0x1f, 0x29, 0x37);
    private static final Color MUTED = new Color(0x4b, 0x55, 0x63);
    private static final Color RULE = new Color(0xd1, 0xd5, 0xdb);
    private static final Color WARN = new Color(0x92, 0x40, 0x0e);

    private final PDDocument doc = new PDDocument();
    private final ShapedTextWriter text = new ShapedTextWriter(doc);
    private final String footer;
    private final List<PDPage> pages = new ArrayList<>();
    private PDPageContentStream cs;
    private float y;
    private final float width = PDRectangle.A4.getWidth();

    public ReportPdf(String title, List<String> meta, String footer) {
        this.footer = footer;
        newPage();
        draw(title, MARGIN, 16, true, INK);
        y -= 22;
        for (String m : meta) {
            draw(m, MARGIN, 9, false, MUTED);
            y -= 13;
        }
        rule();
        y -= 16;
    }

    public ReportPdf heading(String s) {
        ensure(40);
        y -= 4;
        draw(s, MARGIN, 12, true, INK);
        y -= 18;
        return this;
    }

    public ReportPdf kv(String label, String value, boolean strong) {
        ensure(16);
        draw(label, MARGIN, 9.5f, strong, MUTED);
        float w = text.width(value, 10, strong);
        draw(value, width - MARGIN - w, 10, strong, INK);
        y -= 15;
        return this;
    }

    public ReportPdf note(String s, boolean warning) {
        for (String line : wrap(s, 9, width - 2 * MARGIN)) {
            ensure(14);
            draw(line, MARGIN, 9, false, warning ? WARN : MUTED);
            y -= 13;
        }
        y -= 2;
        return this;
    }

    /** {@code widths} are fractions of the usable width; {@code right[i]} right-aligns column i (amounts). */
    public ReportPdf table(String[] headers, float[] widths, boolean[] right, List<String[]> rows) {
        float usable = width - 2 * MARGIN;
        ensure(40);
        row(headers, widths, right, usable, true);
        for (String[] r : rows) {
            ensure(16);
            row(r, widths, right, usable, false);
        }
        y -= 8;
        return this;
    }

    private void row(String[] cells, float[] widths, boolean[] right, float usable, boolean header) {
        float x = MARGIN;
        float size = header ? 8.5f : 9f;
        for (int i = 0; i < cells.length; i++) {
            float colW = widths[i] * usable;
            String cell = fit(cells[i] == null ? "" : cells[i], size, header, colW - 6);
            float tx = right[i] ? x + colW - 4 - text.width(cell, size, header) : x;
            draw(cell, tx, size, header, header ? MUTED : INK);
            x += colW;
        }
        y -= header ? 6 : 4;
        if (header) {
            rule();
        }
        y -= 10;
    }

    public byte[] finish() {
        try {
            cs.close();
            int total = pages.size();
            for (int i = 0; i < total; i++) {
                try (PDPageContentStream f = new PDPageContentStream(doc, pages.get(i), PDPageContentStream.AppendMode.APPEND, true)) {
                    f.setNonStrokingColor(MUTED);
                    text.draw(f, footer, MARGIN, 30, 7.5f, false);
                    String p = (i + 1) + " / " + total;
                    text.draw(f, p, width - MARGIN - text.width(p, 7.5f, false), 30, 7.5f, false);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        try {
            doc.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ internals

    private void newPage() {
        try {
            if (cs != null) {
                cs.close();
            }
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            pages.add(page);
            cs = new PDPageContentStream(doc, page);
            y = page.getMediaBox().getHeight() - MARGIN - 10;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void ensure(float needed) {
        if (y - needed < BOTTOM) {
            newPage();
        }
    }

    private void draw(String s, float x, float size, boolean bold, Color color) {
        try {
            cs.setNonStrokingColor(color);
            text.draw(cs, s, x, y, size, bold);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void rule() {
        try {
            cs.setStrokingColor(RULE);
            cs.setLineWidth(0.6f);
            cs.moveTo(MARGIN, y);
            cs.lineTo(width - MARGIN, y);
            cs.stroke();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String fit(String s, float size, boolean bold, float max) {
        if (text.width(s, size, bold) <= max) {
            return s;
        }
        String t = s;
        while (t.length() > 1 && text.width(t + "…", size, bold) > max) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "…";
    }

    private List<String> wrap(String s, float size, float max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (text.width(candidate, size, false) > max && !line.isEmpty()) {
                out.add(line.toString());
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(candidate);
            }
        }
        if (!line.isEmpty()) {
            out.add(line.toString());
        }
        return out;
    }
}
