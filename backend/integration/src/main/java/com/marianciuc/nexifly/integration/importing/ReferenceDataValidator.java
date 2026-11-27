package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedRow;
import com.marianciuc.nexifly.integration.importing.RowValidator.RowError;
import com.marianciuc.nexifly.integration.importing.RowValidator.ValidatedRow;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Map → normalize → validate for the reference-data entities of note 24 §5.3: {@code PRICE} (price list update of
 * existing offers) and {@code LOCATION} (company delivery / pickup locations). Columns are found by Polish ERP
 * aliases (Optima, enova, Subiekt exports) compared without case, diacritics, spaces and punctuation, so
 * "Kod pocztowy", "kod_pocztowy" and "KodPocztowy" are the same column. Pure function, unit-tested directly.
 */
public final class ReferenceDataValidator {

    public static final String PRICE = "PRICE";
    public static final String LOCATION = "LOCATION";

    static final List<String> PRICE_SKU = List.of("sku", "indeks", "index", "kod_towaru", "symbol", "externalSku",
            "nr_katalogowy", "kod");
    static final List<String> PRICE_NET = List.of("cena_netto", "cena netto", "netto", "cena", "netPrice", "price",
            "cena_sprzedazy_netto");
    static final List<String> PRICE_CURRENCY = List.of("waluta", "currency");
    static final List<String> PRICE_MOQ = List.of("moq", "min_ilosc", "minimalna_ilosc", "ilosc_minimalna");
    static final List<String> PRICE_CONTRACTOR = List.of("kontrahent", "nip_kontrahenta", "nip kontrahenta",
            "odbiorca", "nabywca", "buyer", "contractor");
    static final List<String> PRICE_FROM = List.of("od", "data_od", "obowiazuje_od", "wazna_od", "validFrom");
    static final List<String> PRICE_TO = List.of("do", "data_do", "obowiazuje_do", "wazna_do", "validTo");
    static final List<String> PRICE_MIN_QTY = List.of("ilosc_min", "ilość min", "prog_ilosci", "minQty");
    /** Normalized key of a contract-price row (NIP digits or the ERP contractor code). */
    public static final String CONTRACTOR = "contractor";

    static final List<String> LOC_CODE = List.of("kod_adresu", "kod adresu", "kod_lokalizacji", "kod", "symbol",
            "gln", "externalId", "external_code", "nr", "id");
    static final List<String> LOC_NAME = List.of("nazwa", "nazwa_lokalizacji", "name");
    static final List<String> LOC_STREET = List.of("ulica", "adres", "ulica_i_numer", "street", "address");
    static final List<String> LOC_POSTAL = List.of("kod_pocztowy", "kod pocztowy", "postalCode", "zip");
    static final List<String> LOC_CITY = List.of("miasto", "miejscowosc", "city");
    static final List<String> LOC_LAT = List.of("szerokosc", "szerokosc_geo", "szer_geo", "lat", "latitude");
    static final List<String> LOC_LNG = List.of("dlugosc", "dlugosc_geo", "dl_geo", "lng", "lon", "longitude");
    static final List<String> LOC_CONTACT = List.of("kontakt", "telefon", "osoba_kontaktowa", "contact");
    static final List<String> LOC_WINDOW = List.of("okno", "okno_dostaw", "godziny_przyjec", "godziny", "window");
    static final List<String> LOC_LIFT = List.of("winda", "wymagana_winda", "rampa_winda", "liftRequired");

    private static final Pattern POSTAL = Pattern.compile("^(\\d{2})-?(\\d{3})$");
    private static final Pattern WINDOW = Pattern.compile("^(\\d{1,2}):(\\d{2})\\s*[-–]\\s*(\\d{1,2}):(\\d{2})$");
    private static final Pattern INTEGER = Pattern.compile("^\\d{1,9}$");
    private static final Pattern DECIMAL = Pattern.compile("^-?\\d{1,3}([.,]\\d{1,8})?$");

    private ReferenceDataValidator() {
    }

    // ------------------------------------------------------------------------------------------------ PRICE

    /**
     * One row = one offer price ({@code Indeks → cena netto}); only existing offers are updated (domain check).
     * With a {@code kontrahent} value the row is a contract price for that buyer (orders price agreement): key
     * {@code Indeks@kontrahent}, optional {@code od}/{@code do} validity and {@code ilosc_min}.
     */
    public static List<ValidatedRow> validatePrices(ParsedFile file) {
        String skuColumn = header(file.headers(), PRICE_SKU);
        String priceColumn = header(file.headers(), PRICE_NET);
        if (skuColumn == null) {
            throw new ImportParser.FileRejected("Plik cennika nie ma kolumny SKU (sku / indeks / kod_towaru).");
        }
        if (priceColumn == null) {
            throw new ImportParser.FileRejected("Plik cennika nie ma kolumny ceny (cena_netto / cena / netto).");
        }
        String currencyColumn = header(file.headers(), PRICE_CURRENCY);
        String moqColumn = header(file.headers(), PRICE_MOQ);
        String contractorColumn = header(file.headers(), PRICE_CONTRACTOR);
        String fromColumn = header(file.headers(), PRICE_FROM);
        String toColumn = header(file.headers(), PRICE_TO);
        String minQtyColumn = header(file.headers(), PRICE_MIN_QTY);
        Map<String, Integer> firstRow = new HashMap<>();
        List<ValidatedRow> result = new ArrayList<>(file.rows().size());
        for (ParsedRow row : file.rows()) {
            String sku = value(row, skuColumn);
            String contractorRaw = contractorColumn == null ? "" : value(row, contractorColumn);
            String contractor = contractorRaw.isEmpty() ? null : contractorKey(contractorRaw);
            String key = contractor == null ? sku : sku + "@" + contractor;
            RowError error = null;
            Map<String, String> normalized = new LinkedHashMap<>();
            String dupKey = (key + "|" + (fromColumn == null ? "" : value(row, fromColumn))).toUpperCase(Locale.ROOT);
            if (sku.isEmpty()) {
                error = RowValidator.err(IssueCatalog.MISSING_SKU, skuColumn, sku, "", null);
            } else if (firstRow.containsKey(dupKey)) {
                error = RowValidator.err(IssueCatalog.DUPLICATE_SKU, skuColumn, sku, sku,
                        String.valueOf(firstRow.get(dupKey)));
            } else {
                firstRow.put(dupKey, row.rowNo());
                normalized.put("externalSku", sku);
                String raw = value(row, priceColumn);
                String price = RowValidator.parsePrice(raw);
                if (price == null) {
                    error = RowValidator.err(IssueCatalog.PRICE_FORMAT, priceColumn, sku, raw, null);
                } else {
                    normalized.put("netPrice", price);
                }
            }
            if (error == null && currencyColumn != null) {
                String currency = value(row, currencyColumn).toUpperCase(Locale.ROOT);
                if (!currency.isEmpty() && !"PLN".equals(currency) && !"ZŁ".equals(currency) && !"ZL".equals(currency)) {
                    error = RowValidator.err(IssueCatalog.CURRENCY_UNSUPPORTED, currencyColumn, sku, currency, null);
                }
            }
            if (error == null && contractor != null) {
                error = agreement(row, normalized, contractor, contractorColumn, fromColumn, toColumn, minQtyColumn,
                        sku);
            } else if (error == null && moqColumn != null) {
                String moq = value(row, moqColumn);
                if (!moq.isEmpty()) {
                    if (!INTEGER.matcher(moq).matches() || Long.parseLong(moq) <= 0) {
                        error = RowValidator.err(IssueCatalog.MOQ_FORMAT, moqColumn, sku, moq, null);
                    } else {
                        normalized.put("moq", moq);
                    }
                }
            }
            result.add(new ValidatedRow(row.rowNo(), key, values(row), error == null ? normalized : null, error));
        }
        return result;
    }

    /** Contract price fields: contractor (NIP digits or ERP code), validity dates and minimum quantity. */
    private static RowError agreement(ParsedRow row, Map<String, String> n, String contractor, String contractorColumn,
                                      String fromColumn, String toColumn, String minQtyColumn, String sku) {
        if (contractor.matches("\\d{10}") && !isValidNip(contractor)) {
            return RowValidator.err(IssueCatalog.CONTRACTOR_INVALID, contractorColumn, sku, contractor, null);
        }
        n.put(CONTRACTOR, contractor);
        LocalDate from = null;
        if (fromColumn != null && !value(row, fromColumn).isEmpty()) {
            from = date(value(row, fromColumn));
            if (from == null) {
                return RowValidator.err(IssueCatalog.DATE_FORMAT, fromColumn, sku, value(row, fromColumn), null);
            }
            n.put("validFrom", from.toString());
        }
        if (toColumn != null && !value(row, toColumn).isEmpty()) {
            LocalDate to = date(value(row, toColumn));
            if (to == null) {
                return RowValidator.err(IssueCatalog.DATE_FORMAT, toColumn, sku, value(row, toColumn), null);
            }
            if (from != null && to.isBefore(from)) {
                return RowValidator.err(IssueCatalog.DATE_RANGE, toColumn, sku, value(row, toColumn), null);
            }
            n.put("validTo", to.toString());
        }
        if (minQtyColumn != null && !value(row, minQtyColumn).isEmpty()) {
            String q = value(row, minQtyColumn);
            if (!INTEGER.matcher(q).matches() || Long.parseLong(q) <= 0) {
                return RowValidator.err(IssueCatalog.MOQ_FORMAT, minQtyColumn, sku, q, null);
            }
            n.put("minQty", q);
        }
        return null;
    }

    /** "PL 526-025-09-95" → "5260250995"; other ERP contractor codes are kept (upper case, trimmed). */
    static String contractorKey(String raw) {
        String digits = raw.replaceAll("[\\s-]", "").replaceFirst("^(?i)PL", "");
        return digits.matches("\\d{10}") ? digits : raw.trim().toUpperCase(Locale.ROOT);
    }

    /** Polish NIP mod-11 checksum (weights 6,5,7,2,3,4,5,6,7). */
    static boolean isValidNip(String nip) {
        if (nip == null || !nip.matches("\\d{10}")) {
            return false;
        }
        int[] w = {6, 5, 7, 2, 3, 4, 5, 6, 7};
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += w[i] * (nip.charAt(i) - '0');
        }
        return sum % 11 == nip.charAt(9) - '0';
    }

    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT));

    /** {@code date_pl} (dd.MM.yyyy) or ISO; null when not a date. */
    static LocalDate date(String raw) {
        for (DateTimeFormatter f : DATES) {
            try {
                return LocalDate.parse(raw.trim(), f);
            } catch (DateTimeParseException e) {
                // next format
            }
        }
        return null;
    }

    // --------------------------------------------------------------------------------------------- LOCATION

    /** One row = one location keyed by the ERP address code ({@code kod adresu}, often the GLN of the place). */
    public static List<ValidatedRow> validateLocations(ParsedFile file) {
        List<String> headers = file.headers();
        String codeColumn = header(headers, LOC_CODE);
        if (codeColumn == null) {
            throw new ImportParser.FileRejected("Plik lokalizacji nie ma kolumny kodu adresu (kod_adresu / kod / gln).");
        }
        String nameColumn = header(headers, LOC_NAME);
        String streetColumn = header(headers, LOC_STREET);
        String postalColumn = header(headers, LOC_POSTAL);
        String cityColumn = header(headers, LOC_CITY);
        String latColumn = header(headers, LOC_LAT);
        String lngColumn = header(headers, LOC_LNG);
        String contactColumn = header(headers, LOC_CONTACT);
        String windowColumn = header(headers, LOC_WINDOW);
        String liftColumn = header(headers, LOC_LIFT);
        Map<String, Integer> firstRow = new HashMap<>();
        List<ValidatedRow> result = new ArrayList<>(file.rows().size());
        for (ParsedRow row : file.rows()) {
            String code = value(row, codeColumn);
            Map<String, String> n = new LinkedHashMap<>();
            RowError error = null;
            if (code.isEmpty()) {
                error = RowValidator.err(IssueCatalog.LOCATION_CODE_MISSING, codeColumn, code, "", null);
            } else if (firstRow.containsKey(code.toUpperCase(Locale.ROOT))) {
                error = RowValidator.err(IssueCatalog.LOCATION_DUPLICATE, codeColumn, code, code,
                        String.valueOf(firstRow.get(code.toUpperCase(Locale.ROOT))));
            } else {
                firstRow.put(code.toUpperCase(Locale.ROOT), row.rowNo());
                n.put("externalCode", code);
                error = required(row, n, "name", nameColumn, "nazwa", code);
            }
            if (error == null) {
                error = required(row, n, "street", streetColumn, "ulica", code);
            }
            if (error == null) {
                error = required(row, n, "postalCode", postalColumn, "kod_pocztowy", code);
                if (error == null) {
                    Matcher m = POSTAL.matcher(n.get("postalCode"));
                    if (m.matches()) {
                        n.put("postalCode", m.group(1) + "-" + m.group(2));
                    } else {
                        error = RowValidator.err(IssueCatalog.POSTAL_CODE_INVALID, postalColumn, code,
                                n.get("postalCode"), null);
                    }
                }
            }
            if (error == null) {
                error = required(row, n, "city", cityColumn, "miasto", code);
            }
            if (error == null) {
                error = geo(row, n, latColumn, lngColumn, code);
            }
            if (error == null && contactColumn != null && !value(row, contactColumn).isEmpty()) {
                n.put("contact", value(row, contactColumn));
            }
            if (error == null && windowColumn != null && !value(row, windowColumn).isEmpty()) {
                error = window(value(row, windowColumn), windowColumn, code, n);
            }
            if (error == null) {
                String lift = liftColumn == null ? "" : value(row, liftColumn);
                Boolean flag = lift.isEmpty() ? Boolean.FALSE : flag(lift);
                if (flag == null) {
                    error = RowValidator.err(IssueCatalog.FLAG_FORMAT, liftColumn, code, lift, null);
                } else {
                    n.put("liftRequired", flag.toString());
                }
            }
            result.add(new ValidatedRow(row.rowNo(), code, values(row), error == null ? n : null, error));
        }
        return result;
    }

    private static RowError required(ParsedRow row, Map<String, String> n, String field, String column, String label,
                                     String code) {
        String v = column == null ? "" : value(row, column);
        if (v.isEmpty()) {
            return RowValidator.err(IssueCatalog.ADDRESS_INCOMPLETE, column == null ? label : column, code, label, null);
        }
        n.put(field, v);
        return null;
    }

    private static RowError geo(ParsedRow row, Map<String, String> n, String latColumn, String lngColumn, String code) {
        String lat = latColumn == null ? "" : value(row, latColumn);
        String lng = lngColumn == null ? "" : value(row, lngColumn);
        if (lat.isEmpty() || lng.isEmpty()) {
            String column = lat.isEmpty() ? (latColumn == null ? "szerokosc" : latColumn)
                    : (lngColumn == null ? "dlugosc" : lngColumn);
            return RowValidator.err(IssueCatalog.GEO_MISSING, column, code, "", null);
        }
        BigDecimal la = coordinate(lat, 90);
        if (la == null) {
            return RowValidator.err(IssueCatalog.GEO_INVALID, latColumn, code, lat, null);
        }
        BigDecimal lo = coordinate(lng, 180);
        if (lo == null) {
            return RowValidator.err(IssueCatalog.GEO_INVALID, lngColumn, code, lng, null);
        }
        n.put("lat", la.toPlainString());
        n.put("lng", lo.toPlainString());
        return null;
    }

    private static RowError window(String raw, String column, String code, Map<String, String> n) {
        Matcher m = WINDOW.matcher(raw);
        if (!m.matches() || !time(m.group(1), m.group(2)) || !time(m.group(3), m.group(4))) {
            return RowValidator.err(IssueCatalog.WINDOW_FORMAT, column, code, raw, null);
        }
        n.put("window", String.format("%02d:%s-%02d:%s", Integer.parseInt(m.group(1)), m.group(2),
                Integer.parseInt(m.group(3)), m.group(4)));
        return null;
    }

    private static boolean time(String h, String m) {
        return Integer.parseInt(h) <= 23 && Integer.parseInt(m) <= 59;
    }

    /** "52,2297" / "52.2297" within ±{@code limit}; null when not a coordinate. */
    static BigDecimal coordinate(String raw, int limit) {
        String s = raw.replace(" ", "").trim();
        if (!DECIMAL.matcher(s).matches()) {
            return null;
        }
        BigDecimal v = new BigDecimal(s.replace(',', '.'));
        return v.abs().compareTo(BigDecimal.valueOf(limit)) > 0 ? null : v;
    }

    /** tak/nie, 1/0, true/false, t/n, yes/no; null when unrecognised. */
    static Boolean flag(String raw) {
        return switch (normalize(raw)) {
            case "tak", "t", "1", "true", "yes", "y", "x" -> Boolean.TRUE;
            case "nie", "n", "0", "false", "no", "" -> Boolean.FALSE;
            default -> null;
        };
    }

    /**
     * Points a domain error code at the file column to fix when the kind has no mapping profile (PRICE, LOCATION):
     * the first header matching the aliases of the field the code is about, otherwise the first column.
     */
    static String columnFor(String code, List<IssueValue> values) {
        List<String> headers = values.stream().map(IssueValue::column).toList();
        String column = null;
        if (code != null && !IssueCatalog.PRICE_OFFER_UNKNOWN.equals(code)) {
            if (code.contains("CONTRACTOR") || code.contains("SELF_PURCHASE") || code.contains("SELLER_MISMATCH")) {
                column = header(headers, PRICE_CONTRACTOR);
            } else if (code.contains("AGREEMENT") || code.contains("DATE")) {
                column = header(headers, PRICE_FROM);
            } else if (code.contains("PRICE") || code.contains("MARGIN")) {
                column = header(headers, PRICE_NET);
            } else if (code.contains("MOQ")) {
                column = header(headers, PRICE_MOQ);
            } else if (code.contains("POSTAL")) {
                column = header(headers, LOC_POSTAL);
            } else if (code.contains("GEO")) {
                column = header(headers, LOC_LAT);
            }
        }
        if (column == null) {
            column = header(headers, PRICE_SKU);
        }
        if (column == null) {
            column = header(headers, LOC_CODE);
        }
        return column != null ? column : headers.isEmpty() ? "" : headers.getFirst();
    }

    /** First header equal to one of the aliases after {@link #normalize}; alias order is the priority. */
    static String header(List<String> headers, List<String> aliases) {
        for (String alias : aliases) {
            String wanted = normalize(alias);
            for (String h : headers) {
                if (normalize(h).equals(wanted)) {
                    return h;
                }
            }
        }
        return null;
    }

    /** Lower case without diacritics (ł → l), spaces, underscores and punctuation. */
    static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(s.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replace('ł', 'l');
        return decomposed.replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]", "");
    }

    private static String value(ParsedRow row, String column) {
        String v = row.values().get(column);
        return v == null ? "" : v.trim();
    }

    private static List<IssueValue> values(ParsedRow row) {
        return row.values().entrySet().stream().map(e -> new IssueValue(e.getKey(), e.getValue())).toList();
    }
}
