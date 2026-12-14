package com.marianciuc.nexifly.integration.importing;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Parses a CSV or JSON payload into ordered column → value rows. File-level problems throw {@link FileRejected}. */
public class ImportParser {

    private final JsonMapper json;

    public ImportParser(JsonMapper json) {
        this.json = json;
    }

    /** @param firstRowNo file line of the first data row (CSV: 2 because of the header; JSON: 1) */
    public record ParsedRow(int rowNo, Map<String, String> values) {
    }

    public record ParsedFile(List<String> headers, List<ParsedRow> rows) {
    }

    public static class FileRejected extends RuntimeException {
        public FileRejected(String message) {
            super(message);
        }
    }

    public ParsedFile parse(String fileName, String content, String separator) {
        if (content == null || content.isBlank()) {
            throw new FileRejected("Plik jest pusty.");
        }
        String text = content.startsWith("﻿") ? content.substring(1) : content;
        String trimmed = text.stripLeading();
        boolean isJson = (fileName != null && fileName.toLowerCase().endsWith(".json"))
                || trimmed.startsWith("[") || trimmed.startsWith("{");
        return isJson ? parseJson(trimmed) : parseCsv(text, separator);
    }

    ParsedFile parseCsv(String text, String separator) {
        char delimiter = resolveDelimiter(text, separator);
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setDelimiter(delimiter)
                .setHeader()
                .setSkipHeaderRecord(true)
                .setTrim(true)
                .setIgnoreEmptyLines(true)
                .setAllowMissingColumnNames(true)
                .build();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            List<String> headers = parser.getHeaderNames().stream().map(String::trim).toList();
            if (headers.isEmpty() || headers.stream().allMatch(String::isBlank)) {
                throw new FileRejected("Brak wiersza nagłówka.");
            }
            List<ParsedRow> rows = new ArrayList<>();
            for (CSVRecord record : parser) {
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < headers.size(); i++) {
                    values.put(headers.get(i), i < record.size() ? record.get(i).trim() : "");
                }
                rows.add(new ParsedRow((int) record.getRecordNumber() + 1, values));
            }
            return new ParsedFile(headers, rows);
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new FileRejected("Nie można odczytać pliku CSV: " + e.getMessage());
        }
    }

    ParsedFile parseJson(String text) {
        JsonNode root;
        try {
            root = json.readTree(text);
        } catch (RuntimeException e) {
            throw new FileRejected("Nieprawidłowy JSON: " + e.getMessage());
        }
        JsonNode array = root.isArray() ? root : root.path("rows");
        if (!array.isArray()) {
            throw new FileRejected("JSON musi być tablicą obiektów albo obiektem z polem \"rows\".");
        }
        List<String> headers = new ArrayList<>();
        List<ParsedRow> rows = new ArrayList<>();
        int rowNo = 0;
        for (JsonNode node : array) {
            rowNo++;
            if (!node.isObject()) {
                throw new FileRejected("Element " + rowNo + " nie jest obiektem.");
            }
            Map<String, String> values = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                JsonNode v = e.getValue();
                values.put(e.getKey(), v == null || v.isNull() ? "" : (v.isValueNode() ? v.asString() : v.toString()));
                if (!headers.contains(e.getKey())) {
                    headers.add(e.getKey());
                }
            }
            rows.add(new ParsedRow(rowNo, values));
        }
        return new ParsedFile(headers, rows);
    }

    static char resolveDelimiter(String text, String separator) {
        if (separator != null && !separator.isEmpty()) {
            return "\\t".equals(separator) ? '\t' : separator.charAt(0);
        }
        int nl = text.indexOf('\n');
        String first = nl < 0 ? text : text.substring(0, nl);
        long semis = first.chars().filter(c -> c == ';').count();
        long commas = first.chars().filter(c -> c == ',').count();
        long tabs = first.chars().filter(c -> c == '\t').count();
        if (tabs > semis && tabs > commas) {
            return '\t';
        }
        return semis >= commas && semis > 0 ? ';' : ',';
    }
}
