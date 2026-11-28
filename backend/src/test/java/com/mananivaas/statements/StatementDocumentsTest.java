package com.mananivaas.statements;

import static org.assertj.core.api.Assertions.assertThat;

import com.mananivaas.expenses.WaterService;
import com.mananivaas.statements.StatementCalculator.AccountLine;
import com.mananivaas.statements.StatementCalculator.CategoryLine;
import com.mananivaas.statements.StatementCalculator.Disclosures;
import com.mananivaas.statements.StatementCalculator.ExpenseLine;
import com.mananivaas.statements.StatementCalculator.Reconciliation;
import com.mananivaas.statements.StatementCalculator.Snapshot;
import com.mananivaas.statements.StatementCalculator.Totals;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Statement PDF/CSV rendering; writes PNG previews to target/statement-previews for the Telugu visual check. */
class StatementDocumentsTest {

    static Snapshot sample() {
        List<ExpenseLine> lines = new ArrayList<>();
        for (int i = 1; i <= 40; i++) { // enough rows to force a second page
            lines.add(new ExpenseLine(UUID.randomUUID().toString(), String.format("EXP-%06d", i), LocalDate.of(2026, 10, 1 + i % 28),
                    "WATER_TANKER", "Water tanker", "నీటి ట్యాంకర్", "శ్రీ సాయి వాటర్ సప్లయర్స్", "Tanker " + i,
                    new BigDecimal("2800.00"), new BigDecimal("2800.00"), 12000));
        }
        return new Snapshot(StatementCalculator.REPORT_VERSION, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31),
                Instant.parse("2026-11-02T05:00:00Z"), "INR", "గ్రీన్ వ్యూ రెసిడెన్సీ (Green View, demo)",
                List.of(new AccountLine(UUID.randomUUID(), "Society SB", "BANK", new BigDecimal("65000.00"), new BigDecimal("110000.00"),
                        new BigDecimal("87500.00"), new BigDecimal("87500.00"))),
                new Totals(new BigDecimal("65000.00"), new BigDecimal("110000.00"), new BigDecimal("87500.00"), new BigDecimal("0.00"),
                        new BigDecimal("0.00"), new BigDecimal("87500.00")),
                List.of(new CategoryLine("WATER_TANKER", "Water tanker", "నీటి ట్యాంకర్", new BigDecimal("28000.00")),
                        new CategoryLine("STAFF_SALARY", "Staff salaries", "సిబ్బంది జీతాలు", new BigDecimal("59500.00"))),
                lines, new WaterService.Summary(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), 10, 120000,
                        new BigDecimal("28000.00"), new BigDecimal("0.2333"), List.of()),
                new Disclosures(Instant.parse("2026-11-02T05:00:00Z"), new BigDecimal("15000.00"), new BigDecimal("5000.00")),
                new Reconciliation(0, 0, 0, 0, 0), List.of());
    }

    @Test
    void rendersBilingualPaginatedStatementAndEscapedCsv() throws Exception {
        MonthlyStatement s = new MonthlyStatement(UUID.randomUUID(), LocalDate.of(2026, 10, 1), 1, "{}", new BigDecimal("87500.00"),
                UUID.randomUUID(), Instant.now());
        Path dir = Path.of("target", "statement-previews");
        Files.createDirectories(dir);
        for (String locale : List.of("en-IN", "te-IN")) {
            StatementDocuments.Document d = StatementDocuments.pdf(s, sample(), locale, Instant.parse("2026-11-02T06:00:00Z"));
            try (PDDocument doc = Loader.loadPDF(d.bytes())) {
                assertThat(doc.getNumberOfPages()).isGreaterThanOrEqualTo(2);
                String text = new PDFTextStripper().getText(doc);
                assertThat(text).contains("₹87,500.00", "₹65,000.00", "statement-v1", "1 / ");
                ImageIO.write(new PDFRenderer(doc).renderImageWithDPI(0, 90), "png", new File(dir.toFile(), "statement-" + locale + ".png"));
            }
        }
        String csv = new String(StatementDocuments.csv(s, sample(), Instant.now()).bytes(), StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿Report,Monthly cash statement").contains("Summary,Closing balance,87500.00", "Currency,INR");
    }
}
