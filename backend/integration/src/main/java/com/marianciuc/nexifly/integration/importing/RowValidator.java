package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMappingRow;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Map → normalize → validate (spec 24 §5, rules of {@code FieldMappingRow.rule}). Pure function: no I/O, so it is
 * unit-tested directly (T-INT-01).
 */
public final class RowValidator {

    /** Default OFFERS mapping (ERP export with Polish headers, as the UI mapping screen shows). */
    public static final List<FieldMappingRow> DEFAULT_OFFER_MAPPING = List.of(
            new FieldMappingRow("sku", "externalSku", "single", "ON-4471"),
            new FieldMappingRow("nazwa", "offerName", null, "Folia stretch 23 µm 500 mm"),
            new FieldMappingRow("ean", "gtin", "catalogCheck", "5901234123457"),
            new FieldMappingRow("cena_netto", "netPrice", "decimalComma", "17,20"),
            new FieldMappingRow("moq", "moq", "integer", "40"),
            new FieldMappingRow("magazyn", "warehouse", "warehouseCode", "WAW1"));

    private static final Pattern PRICE = Pattern.compile("^\\d+(\\.\\d{1,2})?$");
    private static final Pattern INTEGER = Pattern.compile("^\\d+$");
    private static final Pattern WAREHOUSE = Pattern.compile("^[A-Z0-9-]{2,16}$");
    private static final List<String> GENERIC_KEYS =
            List.of("externalid", "external_id", "nr", "numer", "number", "indeks", "sku", "id");

    private RowValidator() {
    }

    public record RowError(String code, String column, String message, String detail) {
    }

    public record ValidatedRow(int rowNo, String sku, List<IssueValue> values, Map<String, String> normalized,
                               RowError error) {
        public boolean valid() {
            return error == null;
        }
    }

    public static List<ValidatedRow> validate(String kind, ParsedFile file, List<FieldMappingRow> mapping) {
        return switch (kind) {
            case "OFFERS" -> validateOffers(file, mapping);
            case ReferenceDataValidator.PRICE -> ReferenceDataValidator.validatePrices(file);
            case ReferenceDataValidator.LOCATION -> ReferenceDataValidator.validateLocations(file);
            default -> validateGeneric(file);
        };
    }

    static List<ValidatedRow> validateOffers(ParsedFile file, List<FieldMappingRow> mapping) {
        List<FieldMappingRow> effective = mapping == null || mapping.isEmpty() ? DEFAULT_OFFER_MAPPING : mapping;
        Map<String, String> fieldToColumn = new LinkedHashMap<>();
        Map<String, String> fieldRule = new HashMap<>();
        for (FieldMappingRow row : effective) {
            String header = findHeader(file.headers(), row.column());
            if (header == null) {
                header = findHeader(file.headers(), row.field());
            }
            if (header != null) {
                fieldToColumn.putIfAbsent(row.field(), header);
                fieldRule.putIfAbsent(row.field(), row.rule());
            }
        }
        // optional catalog category for new products (not part of the UI mapping): a `kategoria`/`category` column
        if (!fieldToColumn.containsKey("category")) {
            String header = findHeader(file.headers(), "kategoria");
            header = header != null ? header : findHeader(file.headers(), "category");
            if (header != null) {
                fieldToColumn.put("category", header);
            }
        }
        if (!fieldToColumn.containsKey("externalSku")) {
            throw new ImportParser.FileRejected("Plik nie pasuje do mapowania kolumn (brak kolumny SKU).");
        }
        String skuColumn = fieldToColumn.get("externalSku");
        // Duplicates inside one file are collapsed before any domain call (flow 47 §3): the first row wins.
        boolean unique = true;
        Map<String, Integer> firstRowOfSku = new HashMap<>();
        List<ValidatedRow> result = new ArrayList<>(file.rows().size());
        for (ParsedRow row : file.rows()) {
            List<IssueValue> values = row.values().entrySet().stream()
                    .map(e -> new IssueValue(e.getKey(), e.getValue())).toList();
            String sku = row.values().getOrDefault(skuColumn, "").trim();
            RowError error = null;
            Map<String, String> normalized = new LinkedHashMap<>();
            if (sku.isEmpty()) {
                error = err(IssueCatalog.MISSING_SKU, skuColumn, sku, "", null);
            } else if (unique && firstRowOfSku.containsKey(sku)) {
                error = err(IssueCatalog.DUPLICATE_SKU, skuColumn, sku, sku, String.valueOf(firstRowOfSku.get(sku)));
            } else {
                firstRowOfSku.put(sku, row.rowNo());
                normalized.put("externalSku", sku);
            }
            for (var entry : fieldToColumn.entrySet()) {
                if (error != null) {
                    break;
                }
                String field = entry.getKey();
                String column = entry.getValue();
                String raw = row.values().getOrDefault(column, "").trim();
                switch (field) {
                    case "externalSku" -> { }
                    case "offerName" -> putIfPresent(normalized, "offerName", raw);
                    case "category" -> putIfPresent(normalized, "category", raw);
                    case "gtin" -> {
                        if (!raw.isEmpty()) {
                            if ("catalogCheck".equals(fieldRule.get(field)) && !isValidGtin(raw)) {
                                error = err(IssueCatalog.GTIN_INVALID, column, sku, raw, null);
                            } else {
                                normalized.put("gtin", raw);
                            }
                        }
                    }
                    case "netPrice" -> {
                        String price = parsePrice(raw);
                        if (price == null) {
                            error = err(IssueCatalog.PRICE_FORMAT, column, sku, raw, null);
                        } else {
                            normalized.put("netPrice", price);
                        }
                    }
                    case "moq" -> {
                        if (!raw.isEmpty()) {
                            if (!INTEGER.matcher(raw).matches() || Long.parseLong(raw.length() > 9 ? "0" : raw) <= 0) {
                                error = err(IssueCatalog.MOQ_FORMAT, column, sku, raw, null);
                            } else {
                                normalized.put("moq", raw);
                            }
                        }
                    }
                    case "warehouse" -> {
                        if (!raw.isEmpty()) {
                            String code = raw.toUpperCase(Locale.ROOT);
                            if (!WAREHOUSE.matcher(code).matches()) {
                                error = err(IssueCatalog.WAREHOUSE_CODE, column, sku, raw, null);
                            } else {
                                normalized.put("warehouseCode", code);
                            }
                        }
                    }
                    default -> { }
                }
            }
            result.add(new ValidatedRow(row.rowNo(), sku, values, error == null ? normalized : null, error));
        }
        return result;
    }

    static List<ValidatedRow> validateGeneric(ParsedFile file) {
        String keyColumn = null;
        for (String candidate : GENERIC_KEYS) {
            keyColumn = findHeader(file.headers(), candidate);
            if (keyColumn != null) {
                break;
            }
        }
        List<ValidatedRow> result = new ArrayList<>();
        for (ParsedRow row : file.rows()) {
            List<IssueValue> values = row.values().entrySet().stream()
                    .map(e -> new IssueValue(e.getKey(), e.getValue())).toList();
            String key = keyColumn == null ? "" : row.values().getOrDefault(keyColumn, "").trim();
            if (key.isEmpty()) {
                result.add(new ValidatedRow(row.rowNo(), key, values, null,
                        err(IssueCatalog.MISSING_SKU, keyColumn == null ? "nr" : keyColumn, key, "", null)));
            } else {
                Map<String, String> normalized = new LinkedHashMap<>(row.values());
                normalized.put("externalId", key);
                result.add(new ValidatedRow(row.rowNo(), key, values, normalized, null));
            }
        }
        return result;
    }

    static RowError err(String code, String column, String sku, String value, String arg) {
        IssueCatalog.Texts t = IssueCatalog.texts(code, sku, value, arg, null);
        return new RowError(code, column, t.message(), t.detail());
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null && !value.isEmpty()) {
            map.put(key, value);
        }
    }

    static String findHeader(List<String> headers, String name) {
        if (name == null) {
            return null;
        }
        for (String h : headers) {
            if (h.trim().equalsIgnoreCase(name.trim())) {
                return h;
            }
        }
        return null;
    }

    /** {@code pl_decimal}: "1 234,50" / "17,2" / "17.20" → "1234.50"; null when not a positive amount. */
    public static String parsePrice(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replace(" ", "").replace(" ", "").replace("zł", "").trim();
        if (s.contains(",")) {
            s = s.replace(".", "").replace(',', '.');
        }
        if (!PRICE.matcher(s).matches()) {
            return null;
        }
        BigDecimal value = new BigDecimal(s);
        if (value.signum() <= 0) {
            return null;
        }
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    /** GS1 mod-10 check digit for GTIN-8/12/13/14. */
    public static boolean isValidGtin(String gtin) {
        if (gtin == null || !gtin.matches("\\d{8}|\\d{12,14}")) {
            return false;
        }
        int sum = 0;
        int len = gtin.length();
        for (int i = 0; i < len - 1; i++) {
            int digit = gtin.charAt(i) - '0';
            int posFromRight = len - 1 - i;
            sum += posFromRight % 2 == 1 ? digit * 3 : digit;
        }
        int check = (10 - sum % 10) % 10;
        return check == gtin.charAt(len - 1) - '0';
    }
}
