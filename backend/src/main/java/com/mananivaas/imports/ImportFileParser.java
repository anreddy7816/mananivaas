package com.mananivaas.imports;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.mananivaas.common.error.ApiException;

/** Reads CSV (UTF-8) or XLSX (first sheet) into header-keyed rows. No formulas are evaluated. */
public final class ImportFileParser {
    public static final int MAX_ROWS = 5000;
    public static final long MAX_BYTES = 2L * 1024 * 1024;

    public record Parsed(List<String> headers, List<RawRow> rows) {
    }

    private ImportFileParser() {
    }

    public static Parsed parse(byte[] bytes, String fileName) {
        if (bytes.length == 0) {
            throw ApiException.unprocessable("FILE_EMPTY", "The file is empty");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "File exceeds 2 MB");
        }
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        boolean zipMagic = bytes.length > 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
        if (name.endsWith(".xlsx")) {
            if (!zipMagic) {
                throw ApiException.unprocessable("FILE_TYPE_INVALID", "File content is not a valid XLSX workbook");
            }
            return parseXlsx(bytes);
        }
        if (name.endsWith(".csv")) {
            if (zipMagic) {
                throw ApiException.unprocessable("FILE_TYPE_INVALID", "File content does not match the .csv extension");
            }
            return parseCsv(bytes);
        }
        throw ApiException.unprocessable("FILE_TYPE_INVALID", "Only .csv and .xlsx files are accepted");
    }

    static String normalizeHeader(String h) {
        return h == null ? "" : h.replace("﻿", "").trim().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    private static Parsed parseCsv(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw ApiException.unprocessable("FILE_ENCODING_INVALID", "CSV must be UTF-8 encoded");
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        try (CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true).setTrim(true).get().parse(new StringReader(text))) {
            List<String> headers = parser.getHeaderNames().stream().map(ImportFileParser::normalizeHeader).toList();
            List<RawRow> rows = new ArrayList<>();
            for (CSVRecord rec : parser) {
                if (rows.size() >= MAX_ROWS) {
                    throw ApiException.unprocessable("TOO_MANY_ROWS", "A file may contain at most " + MAX_ROWS + " rows");
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < headers.size() && i < rec.size(); i++) {
                    values.put(headers.get(i), rec.get(i));
                }
                if (values.values().stream().allMatch(v -> v == null || v.isBlank())) {
                    continue;
                }
                rows.add(new RawRow((int) rec.getRecordNumber() + 1, values));
            }
            return new Parsed(headers, rows);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw ApiException.unprocessable("FILE_UNREADABLE", "The CSV file could not be read");
        }
    }

    private static Parsed parseXlsx(byte[] bytes) {
        DataFormatter fmt = new DataFormatter(Locale.ROOT);
        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (wb.getNumberOfSheets() == 0) {
                throw ApiException.unprocessable("FILE_EMPTY", "The workbook has no sheets");
            }
            Sheet sheet = wb.getSheetAt(0);
            Row headerRow = sheet.getRow(sheet.getFirstRowNum());
            if (headerRow == null) {
                throw ApiException.unprocessable("FILE_EMPTY", "The sheet has no header row");
            }
            List<String> headers = new ArrayList<>();
            for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                headers.add(normalizeHeader(fmt.formatCellValue(headerRow.getCell(c))));
            }
            List<RawRow> rows = new ArrayList<>();
            for (int r = headerRow.getRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (int c = 0; c < headers.size(); c++) {
                    values.put(headers.get(c), cellText(row.getCell(c), fmt));
                }
                if (values.values().stream().allMatch(v -> v == null || v.isBlank())) {
                    continue;
                }
                if (rows.size() >= MAX_ROWS) {
                    throw ApiException.unprocessable("TOO_MANY_ROWS", "A file may contain at most " + MAX_ROWS + " rows");
                }
                rows.add(new RawRow(r + 1, values));
            }
            return new Parsed(headers, rows);
        } catch (IOException | RuntimeException e) {
            if (e instanceof ApiException api) {
                throw api;
            }
            throw ApiException.unprocessable("FILE_UNREADABLE", "The XLSX file could not be read");
        }
    }

    private static String cellText(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        if (type == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.getLocalDateTimeCellValue().toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE);
        }
        if (cell.getCellType() == CellType.FORMULA) {
            // Never evaluate; use the cached result only.
            return switch (type) {
                case NUMERIC -> fmt.formatRawCellContents(cell.getNumericCellValue(), -1, "General");
                case STRING -> cell.getStringCellValue();
                case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
                default -> null;
            };
        }
        return fmt.formatCellValue(cell);
    }
}
