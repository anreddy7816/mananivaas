package com.mananivaas.receipts;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.mananivaas.receipts.pdf.ReceiptPdfRenderer;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer.Line;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer.ReceiptDocument;

/**
 * Receipt PDF rendering. Besides content checks, PNG previews are written to
 * {@code target/receipt-previews} for the visual Telugu shaping check required by spec §9.
 */
class ReceiptPdfRendererTest {

    static ReceiptDocument sample(ReceiptPdfRenderer.Status status, BigDecimal refunded) {
        return new ReceiptDocument("శ్రీ సాయి రెసిడెన్సీ (Sri Sai Residency)", "RCP-000042", Instant.parse("2026-11-05T06:30:00Z"),
                "A-101", "PAY-000117", new BigDecimal("125000.00"), refunded, "ONLINE", "mock_pay_1234abcd",
                LocalDate.of(2026, 11, 5),
                List.of(new Line("INV-000201", "ARREARS", LocalDate.of(2026, 9, 1), new BigDecimal("2500.00")),
                        new Line("INV-000250", "MAINTENANCE", LocalDate.of(2026, 11, 1), new BigDecimal("2500.00"))),
                new BigDecimal("120000.00"), status);
    }

    @Test
    void rendersTeluguAndEnglishReceiptsWithEmbeddedFontsAndSearchableText() throws Exception {
        Path dir = Path.of("target", "receipt-previews");
        Files.createDirectories(dir);
        for (String locale : List.of("en-IN", "te-IN")) {
            byte[] pdf = ReceiptPdfRenderer.render(sample(ReceiptPdfRenderer.Status.ISSUED, BigDecimal.ZERO.setScale(2)), locale,
                    Instant.parse("2026-11-05T07:00:00Z"));
            assertThat(new String(pdf, 0, 5)).isEqualTo("%PDF-");
            try (PDDocument doc = Loader.loadPDF(pdf)) {
                assertThat(doc.getNumberOfPages()).isEqualTo(1);
                String text = new PDFTextStripper().getText(doc);
                assertThat(text).contains("RCP-000042", "A-101", "₹1,25,000.00", "INV-000250");
                if (locale.equals("te-IN")) {
                    assertThat(text).contains("రసీదు");
                } else {
                    assertThat(text).contains("Payment receipt", "Amount received");
                }
                // every font used is embedded (no reliance on viewer fonts)
                for (var name : doc.getPage(0).getResources().getFontNames()) {
                    PDFont f = doc.getPage(0).getResources().getFont(name);
                    assertThat(f.isEmbedded()).as(f.getName()).isTrue();
                }
                BufferedImage img = new PDFRenderer(doc).renderImageWithDPI(0, 110);
                ImageIO.write(img, "png", new File(dir.toFile(), "receipt-" + locale + ".png"));
                assertThat(darkPixels(img)).as("visible glyphs painted").isGreaterThan(5_000);
            }
        }
    }

    @Test
    void reversedAndPartiallyRefundedReceiptsAreClearlyMarked() throws Exception {
        Files.createDirectories(Path.of("target", "receipt-previews"));
        byte[] reversed = ReceiptPdfRenderer.render(sample(ReceiptPdfRenderer.Status.REVERSED, new BigDecimal("125000.00")), "en-IN",
                Instant.now());
        byte[] partial = ReceiptPdfRenderer.render(sample(ReceiptPdfRenderer.Status.PARTIALLY_REFUNDED, new BigDecimal("500.00")),
                "te-IN", Instant.now());
        try (PDDocument a = Loader.loadPDF(reversed); PDDocument b = Loader.loadPDF(partial)) {
            assertThat(new PDFTextStripper().getText(a)).contains("REVERSED", "Refunded / reversed");
            assertThat(new PDFTextStripper().getText(b)).contains("₹500.00");
            ImageIO.write(new PDFRenderer(a).renderImageWithDPI(0, 110), "png",
                    new File(Path.of("target", "receipt-previews").toFile(), "receipt-reversed-en-IN.png"));
            ImageIO.write(new PDFRenderer(b).renderImageWithDPI(0, 110), "png",
                    new File(Path.of("target", "receipt-previews").toFile(), "receipt-partial-te-IN.png"));
        }
    }

    @Test
    void indianDigitGrouping() {
        assertThat(ReceiptPdfRenderer.inr(new BigDecimal("0.00"))).isEqualTo("₹0.00");
        assertThat(ReceiptPdfRenderer.inr(new BigDecimal("999.50"))).isEqualTo("₹999.50");
        assertThat(ReceiptPdfRenderer.inr(new BigDecimal("2500.00"))).isEqualTo("₹2,500.00");
        assertThat(ReceiptPdfRenderer.inr(new BigDecimal("125000.00"))).isEqualTo("₹1,25,000.00");
        assertThat(ReceiptPdfRenderer.inr(new BigDecimal("12345678.90"))).isEqualTo("₹1,23,45,678.90");
    }

    private static int darkPixels(BufferedImage img) {
        Raster r = img.getRaster();
        int dark = 0;
        int[] px = new int[4];
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                r.getPixel(x, y, px);
                if (px[0] + px[1] + px[2] < 300) {
                    dark++;
                }
            }
        }
        return dark;
    }
}
