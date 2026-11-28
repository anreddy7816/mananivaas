package com.mananivaas.receipts.pdf;

import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;

/**
 * Draws mixed English/Telugu text into a PDF with correct Telugu shaping (conjuncts, vowel signs,
 * reordering) — something PDFBox's own text layout does not do for Telugu.
 *
 * <p>Each script run is shaped by the JDK's OpenType layout engine (HarfBuzz) with the embedded
 * Noto fonts (SIL OFL), and the resulting glyph outlines are painted as vector paths, so every viewer
 * renders exactly what was shaped. An invisible text layer (render mode NEITHER) with the same fonts
 * embedded is added on top so text can be searched and copied.
 *
 * <p>Not thread-safe per document; the AWT fonts themselves are shared and immutable.
 */
public final class ShapedTextWriter {

    private static final FontRenderContext FRC = new FontRenderContext(new AffineTransform(), true, true);
    private static final Font LATIN = load("/fonts/NotoSans-Regular.ttf");
    private static final Font LATIN_BOLD = load("/fonts/NotoSans-Bold.ttf");
    private static final Font TELUGU = load("/fonts/NotoSansTelugu-Regular.ttf");
    private static final Font TELUGU_BOLD = load("/fonts/NotoSansTelugu-Bold.ttf");

    private final PDDocument doc;
    private PDType0Font pdLatin;
    private PDType0Font pdLatinBold;
    private PDType0Font pdTelugu;
    private PDType0Font pdTeluguBold;

    public ShapedTextWriter(PDDocument doc) {
        this.doc = doc;
    }

    private record Run(String text, boolean telugu) {
    }

    /** Width in points of {@code text} at {@code size}. */
    public float width(String text, float size, boolean bold) {
        float w = 0;
        for (Run run : runs(text)) {
            w += advance(layout(run, size, bold));
        }
        return w;
    }

    /** Paints {@code text} with its baseline at {@code y}; the caller sets the fill colour. */
    public void draw(PDPageContentStream cs, String text, float x, float y, float size, boolean bold) throws IOException {
        float pen = x;
        for (Run run : runs(text)) {
            GlyphVector gv = layout(run, size, bold);
            fillOutline(cs, gv, pen, y);
            invisibleText(cs, run, pen, y, size, bold);
            pen += advance(gv);
        }
    }

    // ------------------------------------------------------------------ internals

    private static GlyphVector layout(Run run, float size, boolean bold) {
        Font base = run.telugu() ? (bold ? TELUGU_BOLD : TELUGU) : (bold ? LATIN_BOLD : LATIN);
        Font font = base.deriveFont(size);
        char[] chars = run.text().toCharArray();
        return font.layoutGlyphVector(FRC, chars, 0, chars.length, Font.LAYOUT_LEFT_TO_RIGHT);
    }

    private static float advance(GlyphVector gv) {
        return (float) gv.getGlyphPosition(gv.getNumGlyphs()).getX();
    }

    /** AWT space is y-down; PDF space is y-up. */
    private static void fillOutline(PDPageContentStream cs, GlyphVector gv, float x, float y) throws IOException {
        PathIterator it = gv.getOutline().getPathIterator(null);
        float[] c = new float[6];
        float lastX = 0;
        float lastY = 0;
        boolean any = false;
        while (!it.isDone()) {
            int type = it.currentSegment(c);
            switch (type) {
                case PathIterator.SEG_MOVETO -> {
                    cs.moveTo(x + c[0], y - c[1]);
                    lastX = c[0];
                    lastY = c[1];
                    any = true;
                }
                case PathIterator.SEG_LINETO -> {
                    cs.lineTo(x + c[0], y - c[1]);
                    lastX = c[0];
                    lastY = c[1];
                }
                case PathIterator.SEG_QUADTO -> {
                    // Quadratic -> cubic: control points at 2/3 towards the quadratic control point.
                    float c1x = lastX + 2f / 3f * (c[0] - lastX);
                    float c1y = lastY + 2f / 3f * (c[1] - lastY);
                    float c2x = c[2] + 2f / 3f * (c[0] - c[2]);
                    float c2y = c[3] + 2f / 3f * (c[1] - c[3]);
                    cs.curveTo(x + c1x, y - c1y, x + c2x, y - c2y, x + c[2], y - c[3]);
                    lastX = c[2];
                    lastY = c[3];
                }
                case PathIterator.SEG_CUBICTO -> {
                    cs.curveTo(x + c[0], y - c[1], x + c[2], y - c[3], x + c[4], y - c[5]);
                    lastX = c[4];
                    lastY = c[5];
                }
                case PathIterator.SEG_CLOSE -> cs.closePath();
                default -> throw new IllegalStateException("Unknown path segment " + type);
            }
            it.next();
        }
        if (any) {
            if (it.getWindingRule() == PathIterator.WIND_EVEN_ODD) {
                cs.fillEvenOdd();
            } else {
                cs.fill();
            }
        }
    }

    private void invisibleText(PDPageContentStream cs, Run run, float x, float y, float size, boolean bold) throws IOException {
        if (run.text().isBlank()) {
            return;
        }
        PDType0Font font = pdFont(run.telugu(), bold);
        String text = run.telugu() ? run.text().replace("‌", "").replace("‍", "") : run.text();
        try {
            font.encode(text); // fails fast if a code point has no direct glyph mapping
        } catch (IllegalArgumentException | IOException e) {
            return; // the visible outlines are authoritative; skip the search layer for this run
        }
        cs.beginText();
        cs.setRenderingMode(RenderingMode.NEITHER);
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(text);
        cs.endText();
    }

    private PDType0Font pdFont(boolean telugu, boolean bold) throws IOException {
        if (telugu) {
            if (bold) {
                return pdTeluguBold != null ? pdTeluguBold : (pdTeluguBold = embed("/fonts/NotoSansTelugu-Bold.ttf"));
            }
            return pdTelugu != null ? pdTelugu : (pdTelugu = embed("/fonts/NotoSansTelugu-Regular.ttf"));
        }
        if (bold) {
            return pdLatinBold != null ? pdLatinBold : (pdLatinBold = embed("/fonts/NotoSans-Bold.ttf"));
        }
        return pdLatin != null ? pdLatin : (pdLatin = embed("/fonts/NotoSans-Regular.ttf"));
    }

    private PDType0Font embed(String resource) throws IOException {
        try (InputStream in = ShapedTextWriter.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Missing font " + resource);
            }
            return PDType0Font.load(doc, in, true);
        }
    }

    /** Splits text into Telugu and non-Telugu runs; spaces and joiners stay with the current run. */
    static List<Run> runs(String text) {
        List<Run> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        Boolean currentTelugu = null;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            boolean neutral = cp == ' ' || cp == 0x200C || cp == 0x200D;
            boolean telugu = cp >= 0x0C00 && cp <= 0x0C7F;
            if (!neutral && currentTelugu != null && telugu != currentTelugu) {
                out.add(new Run(current.toString(), currentTelugu));
                current.setLength(0);
            }
            if (!neutral || currentTelugu == null) {
                currentTelugu = neutral ? Boolean.FALSE : telugu;
            }
            current.appendCodePoint(cp);
            i += Character.charCount(cp);
        }
        if (!current.isEmpty()) {
            out.add(new Run(current.toString(), currentTelugu != null && currentTelugu));
        }
        return out;
    }

    private static Font load(String resource) {
        try (InputStream in = ShapedTextWriter.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing font resource " + resource);
            }
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (FontFormatException e) {
            throw new IllegalStateException("Bad font " + resource, e);
        }
    }
}
