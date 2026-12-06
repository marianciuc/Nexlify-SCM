package com.marianciuc.nexifly.integration.opening;

import com.marianciuc.nexifly.integration.importing.ImportParser.FileRejected;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedRow;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * Reads the first sheet of an XLSX with the JDK only ({@link ZipInputStream} + StAX): shared and inline strings,
 * numbers as plain text (no exponent, no trailing {@code .0}). Dates are not interpreted: a date-formatted numeric
 * cell arrives as its serial number. DTDs and external entities are off, and the limits are enforced while
 * inflating, so a zip bomb is rejected without being inflated. Any malformed archive is {@link FileRejected}.
 */
public final class XlsxReader {

    public static final int MAX_DATA_ROWS = 5000;
    public static final long MAX_COMPRESSED_BYTES = 5L * 1024 * 1024;
    public static final long MAX_INFLATED_BYTES = 50L * 1024 * 1024;
    public static final int MAX_ENTRIES = 200;
    private static final int MAX_COLUMNS = 200;
    /** Logical size: a cell, and the sum of all resolved cells of the sheet (shared strings amplify a small file). */
    public static final int MAX_CELL_CHARS = 1024;
    public static final long MAX_SHEET_CHARS = 16L * 1024 * 1024;

    private static final String WORKBOOK = "xl/workbook.xml";
    private static final String RELS = "xl/_rels/workbook.xml.rels";
    private static final String SHARED = "xl/sharedStrings.xml";

    private XlsxReader() {
    }

    public static ParsedFile read(byte[] file) {
        if (file == null || file.length == 0) {
            throw new FileRejected("Plik jest pusty.");
        }
        if (file.length > MAX_COMPRESSED_BYTES) {
            throw new FileRejected("Plik XLSX jest większy niż " + MAX_COMPRESSED_BYTES / (1024 * 1024) + " MB.");
        }
        Map<String, byte[]> parts = unzip(file);
        try {
            String sheetPath = firstSheetPath(parts);
            byte[] sheet = parts.get(sheetPath);
            if (sheet == null) {
                throw new FileRejected("Plik XLSX nie zawiera arkusza.");
            }
            List<String> shared = parts.containsKey(SHARED) ? sharedStrings(parts.get(SHARED)) : List.of();
            return sheet(sheet, shared);
        } catch (XMLStreamException | RuntimeException e) {
            if (e instanceof FileRejected rejected) {
                throw rejected;
            }
            throw new FileRejected("Nie można odczytać pliku XLSX: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------------------------------ zip

    /** Keeps the parts that matter; every entry counts against the inflated-bytes budget while it is read. */
    private static Map<String, byte[]> unzip(byte[] file) {
        Map<String, byte[]> parts = new HashMap<>();
        long inflated = 0;
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
            ZipEntry entry;
            byte[] buffer = new byte[16 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) {
                    throw new FileRejected("Plik XLSX zawiera zbyt wiele elementów.");
                }
                String name = entry.getName();
                boolean keep = name.equals(WORKBOOK) || name.equals(RELS) || name.equals(SHARED)
                        || name.startsWith("xl/worksheets/") && name.endsWith(".xml");
                ByteArrayOutputStream kept = keep ? new ByteArrayOutputStream() : null;
                int n;
                while ((n = zip.read(buffer)) > 0) {
                    inflated += n;
                    if (inflated > MAX_INFLATED_BYTES) {
                        throw new FileRejected("Plik XLSX po rozpakowaniu jest większy niż "
                                + MAX_INFLATED_BYTES / (1024 * 1024) + " MB.");
                    }
                    if (kept != null) {
                        kept.write(buffer, 0, n);
                    }
                }
                if (kept != null) {
                    parts.put(name, kept.toByteArray());
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof FileRejected rejected) {
                throw rejected;
            }
            throw new FileRejected("To nie jest poprawny plik XLSX.");
        }
        if (parts.isEmpty()) {
            throw new FileRejected("To nie jest poprawny plik XLSX.");
        }
        return parts;
    }

    // ------------------------------------------------------------------------------------------ workbook

    /** The sheet the workbook lists first; without a readable workbook the lowest-numbered worksheet part. */
    private static String firstSheetPath(Map<String, byte[]> parts) throws XMLStreamException {
        if (parts.containsKey(WORKBOOK) && parts.containsKey(RELS)) {
            String rid = firstSheetRelationId(parts.get(WORKBOOK));
            Map<String, String> targets = relationshipTargets(parts.get(RELS));
            String target = rid == null ? null : targets.get(rid);
            if (target != null) {
                String path = target.startsWith("/") ? target.substring(1) : "xl/" + target;
                if (parts.containsKey(path)) {
                    return path;
                }
            }
        }
        Map<String, String> sorted = new TreeMap<>();
        parts.keySet().stream().filter(k -> k.startsWith("xl/worksheets/")).forEach(k -> sorted.put(k, k));
        return sorted.values().stream().findFirst().orElse("");
    }

    private static String firstSheetRelationId(byte[] workbook) throws XMLStreamException {
        XMLStreamReader r = reader(workbook);
        while (r.hasNext()) {
            if (r.next() == XMLStreamConstants.START_ELEMENT && "sheet".equals(r.getLocalName())) {
                for (int i = 0; i < r.getAttributeCount(); i++) {
                    if ("id".equals(r.getAttributeLocalName(i))) {
                        return r.getAttributeValue(i);
                    }
                }
            }
        }
        return null;
    }

    private static Map<String, String> relationshipTargets(byte[] rels) throws XMLStreamException {
        Map<String, String> out = new HashMap<>();
        XMLStreamReader r = reader(rels);
        while (r.hasNext()) {
            if (r.next() == XMLStreamConstants.START_ELEMENT && "Relationship".equals(r.getLocalName())) {
                out.put(r.getAttributeValue(null, "Id"), r.getAttributeValue(null, "Target"));
            }
        }
        return out;
    }

    private static List<String> sharedStrings(byte[] xml) throws XMLStreamException {
        List<String> out = new ArrayList<>();
        XMLStreamReader r = reader(xml);
        StringBuilder current = null;
        int phonetic = 0;
        boolean inText = false;
        while (r.hasNext()) {
            switch (r.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    switch (r.getLocalName()) {
                        case "si" -> current = new StringBuilder();
                        case "rPh" -> phonetic++;
                        case "t" -> inText = true;
                        default -> {
                        }
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    if (inText && phonetic == 0 && current != null) {
                        current.append(r.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    switch (r.getLocalName()) {
                        case "t" -> inText = false;
                        case "rPh" -> phonetic--;
                        case "si" -> {
                            out.add(current == null ? "" : current.toString());
                            current = null;
                        }
                        default -> {
                        }
                    }
                }
                default -> {
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------ sheet

    private static ParsedFile sheet(byte[] xml, List<String> shared) throws XMLStreamException {
        XMLStreamReader r = reader(xml);
        List<String> headers = null;
        List<ParsedRow> rows = new ArrayList<>();
        int rowNumber = 0;
        TreeMap<Integer, String> cells = new TreeMap<>();
        int column = 0;
        String type = null;
        StringBuilder value = null;
        boolean inValue = false;
        int phonetic = 0;
        long resolvedChars = 0;
        while (r.hasNext()) {
            switch (r.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    switch (r.getLocalName()) {
                        case "row" -> {
                            String n = r.getAttributeValue(null, "r");
                            rowNumber = n == null ? rowNumber + 1 : parseInt(n, rowNumber + 1);
                            cells = new TreeMap<>();
                            column = -1;
                        }
                        case "c" -> {
                            String ref = r.getAttributeValue(null, "r");
                            column = ref == null ? column + 1 : columnIndex(ref);
                            if (column < 0 || column >= MAX_COLUMNS) {
                                throw new FileRejected("Plik XLSX ma zbyt wiele kolumn.");
                            }
                            type = r.getAttributeValue(null, "t");
                            value = new StringBuilder();
                        }
                        case "rPh" -> phonetic++;
                        case "v", "t" -> inValue = value != null;
                        default -> {
                        }
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    if (inValue && phonetic == 0) {
                        value.append(r.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    switch (r.getLocalName()) {
                        case "v", "t" -> inValue = false;
                        case "rPh" -> phonetic--;
                        case "c" -> {
                            if (value != null) {
                                String text = cellText(type, value.toString(), shared);
                                if (text.length() > MAX_CELL_CHARS) {
                                    throw new FileRejected("Komórka w wierszu " + rowNumber + " ma więcej niż "
                                            + MAX_CELL_CHARS + " znaków.");
                                }
                                resolvedChars += text.length();
                                if (resolvedChars > MAX_SHEET_CHARS) {
                                    throw new FileRejected("Arkusz zawiera więcej niż " + MAX_SHEET_CHARS / (1024 * 1024)
                                            + " MB tekstu komórek.");
                                }
                                cells.put(column, text);
                            }
                            value = null;
                        }
                        case "row" -> {
                            List<String> line = line(cells);
                            if (line.stream().anyMatch(s -> !s.isBlank())) {
                                if (headers == null) {
                                    headers = line.stream().map(String::trim).toList();
                                } else {
                                    if (rows.size() >= MAX_DATA_ROWS) {
                                        throw new FileRejected("Plik ma więcej niż " + MAX_DATA_ROWS
                                                + " wierszy danych.");
                                    }
                                    rows.add(new ParsedRow(rowNumber, toMap(headers, line)));
                                }
                            }
                        }
                        default -> {
                        }
                    }
                }
                default -> {
                }
            }
        }
        if (headers == null) {
            throw new FileRejected("Brak wiersza nagłówka.");
        }
        return new ParsedFile(headers, rows);
    }

    private static List<String> line(TreeMap<Integer, String> cells) {
        int width = cells.isEmpty() ? 0 : cells.lastKey() + 1;
        List<String> line = new ArrayList<>(width);
        for (int i = 0; i < width; i++) {
            line.add(cells.getOrDefault(i, ""));
        }
        return line;
    }

    private static Map<String, String> toMap(List<String> headers, List<String> line) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < headers.size(); i++) {
            values.put(headers.get(i), i < line.size() ? line.get(i).trim() : "");
        }
        return values;
    }

    private static String cellText(String type, String raw, List<String> shared) {
        if (type == null || type.equals("n")) {
            return number(raw);
        }
        return switch (type) {
            case "s" -> {
                int index = parseInt(raw.trim(), -1);
                yield index >= 0 && index < shared.size() ? shared.get(index) : "";
            }
            case "b" -> "1".equals(raw.trim()) ? "TRUE" : "FALSE";
            default -> raw; // inlineStr, str, e, d
        };
    }

    /** {@code 5901234123457}, not {@code 5.90123E+12}; {@code 12.0} becomes {@code 12}. */
    static String number(String raw) {
        String v = raw.trim();
        if (v.isEmpty()) {
            return "";
        }
        try {
            BigDecimal n = new BigDecimal(v);
            // a double carries 15 significant digits: 0.30000000000000004 is 0.3, 5901234123457 stays as it is
            n = n.round(new java.math.MathContext(15, java.math.RoundingMode.HALF_UP));
            BigDecimal stripped = n.stripTrailingZeros();
            return (stripped.scale() < 0 ? stripped.setScale(0) : stripped).toPlainString();
        } catch (NumberFormatException e) {
            return v;
        }
    }

    private static int columnIndex(String ref) {
        int index = 0;
        int i = 0;
        for (; i < ref.length() && Character.isLetter(ref.charAt(i)); i++) {
            index = index * 26 + (Character.toUpperCase(ref.charAt(i)) - 'A' + 1);
            if (index > 100_000) {
                return -1;
            }
        }
        return i == 0 ? -1 : index - 1;
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------------------------------ StAX

    private static XMLStreamReader reader(byte[] xml) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        InputStream in = new ByteArrayInputStream(xml);
        return new DtdRejectingReader(factory.createXMLStreamReader(in));
    }

    /** A document with a DOCTYPE is refused outright: office files never carry one. */
    private static final class DtdRejectingReader extends javax.xml.stream.util.StreamReaderDelegate {
        DtdRejectingReader(XMLStreamReader delegate) {
            super(delegate);
        }

        @Override
        public int next() throws XMLStreamException {
            int event = super.next();
            if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE) {
                throw new FileRejected("Plik XLSX zawiera niedozwoloną deklarację DOCTYPE lub encję.");
            }
            return event;
        }
    }
}
