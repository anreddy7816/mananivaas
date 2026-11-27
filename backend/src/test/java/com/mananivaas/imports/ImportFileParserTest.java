package com.mananivaas.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.imports.ImportFileParser;

class ImportFileParserTest {

    @Test
    void parsesCsvWithBomAndTelugu() {
        String csv = "﻿Block,Flat Code,Member Name\nA,101,రవి కుమార్\n,,\nA,102,\n";
        var p = ImportFileParser.parse(csv.getBytes(StandardCharsets.UTF_8), "flats.csv");
        assertThat(p.headers()).containsExactly("block", "flat_code", "member_name");
        assertThat(p.rows()).hasSize(2);
        assertThat(p.rows().get(0).get("member_name")).isEqualTo("రవి కుమార్");
        assertThat(p.rows().get(0).rowNumber()).isEqualTo(2);
        assertThat(p.rows().get(1).rowNumber()).isEqualTo(4);
    }

    @Test
    void rejectsNonUtf8Csv() {
        byte[] latin1 = "flat_code\nAé\n".getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> ImportFileParser.parse(latin1, "x.csv"))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("FILE_ENCODING_INVALID");
    }

    @Test
    void rejectsMismatchedOrUnsupportedTypes() {
        assertThatThrownBy(() -> ImportFileParser.parse("flat_code\n1".getBytes(), "x.xlsx"))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("FILE_TYPE_INVALID");
        assertThatThrownBy(() -> ImportFileParser.parse("MZ...".getBytes(), "x.exe"))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("FILE_TYPE_INVALID");
        assertThatThrownBy(() -> ImportFileParser.parse(new byte[0], "x.csv"))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("FILE_EMPTY");
    }

    @Test
    void parsesXlsxIncludingDatesWithoutEvaluatingFormulas() throws Exception {
        byte[] bytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("flats");
            Row h = s.createRow(0);
            h.createCell(0).setCellValue("flat_code");
            h.createCell(1).setCellValue("area_sqft");
            h.createCell(2).setCellValue("occupancy_start");
            h.createCell(3).setCellValue("member_name");
            Row r = s.createRow(1);
            r.createCell(0).setCellValue("101");
            r.createCell(1).setCellValue(1250.5);
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd/mm/yyyy"));
            var c = r.createCell(2);
            c.setCellValue(LocalDate.of(2026, 4, 1));
            c.setCellStyle(dateStyle);
            r.createCell(3).setCellFormula("1+1"); // no cached value: must not be evaluated
            wb.write(out);
            bytes = out.toByteArray();
        }
        var p = ImportFileParser.parse(bytes, "flats.XLSX");
        assertThat(p.rows()).hasSize(1);
        var row = p.rows().get(0);
        assertThat(row.get("flat_code")).isEqualTo("101");
        assertThat(row.get("area_sqft")).isEqualTo("1250.5");
        assertThat(row.get("occupancy_start")).isEqualTo("2026-04-01");
        assertThat(row.get("member_name")).isNotEqualTo("2");
    }
}
