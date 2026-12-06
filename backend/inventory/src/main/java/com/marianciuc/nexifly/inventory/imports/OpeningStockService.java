package com.marianciuc.nexifly.inventory.imports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanLimit;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocInput;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocLineInput;
import com.marianciuc.nexifly.inventory.documents.StockDocumentService;
import com.marianciuc.nexifly.inventory.imports.OpeningStockDtos.Issue;
import com.marianciuc.nexifly.inventory.imports.OpeningStockDtos.Report;
import com.marianciuc.nexifly.inventory.imports.OpeningStockDtos.Row;
import com.marianciuc.nexifly.inventory.plan.EntitlementsProjection;
import com.marianciuc.nexifly.inventory.plan.PlanUsage;
import com.marianciuc.nexifly.inventory.product.Gtin;
import com.marianciuc.nexifly.inventory.product.ProductDtos.ProductInput;
import com.marianciuc.nexifly.inventory.product.ProductService;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opening stock from a file: validates every row of the whole file in one pass (existing products, warehouses, GTIN
 * holders and units are each read with one query for the set of values in the file) and, on apply, creates the
 * missing products and one posted PW per warehouse in the caller's single transaction. A dry run only reads.
 *
 * <p>Issue codes (short, stable; not HTTP error codes): REQUIRED, TOO_LONG, INVALID_NUMBER, INVALID_DATE,
 * INVALID_VAT, GTIN_INVALID, UNKNOWN_UNIT, UNIT_MISMATCH, UNKNOWN_WAREHOUSE, CONFLICT, PRODUCT_ARCHIVED,
 * PLAN_LIMIT_EXCEEDED (dry run only, row 0).
 */
@Service
public class OpeningStockService {

    static final int MAX_ISSUES = 500;
    static final String NOTE = "Bilans otwarcia";
    private static final int MAX_QUANTITY = 999_999_999;
    private static final Set<String> VAT_RATES = Set.of("23", "8", "5", "0", "ZW");
    /** Digits, optionally followed by one separator and one or two zeros ({@code 12,0}, {@code 12.00}). */
    private static final Pattern WHOLE = Pattern.compile("\\d+(?:[.,]0{1,2})?");
    /** {@code 1.000} / {@code 1,000}: a thousands separator or a decimal point, no way to tell. */
    private static final Pattern AMBIGUOUS = Pattern.compile("\\d+[.,]\\d{3}");
    private static final Pattern DECIMAL = Pattern.compile("\\d+(?:[.,]\\d+)?|[.,]\\d+");
    /** Thousands groups with a space: one to three digits, then groups of exactly three. */
    private static final Pattern GROUPED = Pattern.compile("\\d{1,3}(?: \\d{3})+(?:[.,]\\d+)?");
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)");
    static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    /** First int of the advisory lock of an apply (second: hash of company and key). */
    private static final int LOCK_NAMESPACE = 0x4F505354;
    private static final int MAX_BATCH = 64;
    /** stock_document_lines.price NUMERIC(15,4) and the cost columns: at most this many integer digits. */
    private static final int MAX_COST_INTEGER_DIGITS = 10;
    /** Line and document values are NUMERIC(15,2): below 10^13 PLN, i.e. 10^15 grosze. */
    private static final BigDecimal MAX_VALUE_GR = BigDecimal.TEN.pow(15);
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final NamedParameterJdbcTemplate jdbc;
    private final ProductService products;
    private final StockDocumentService documents;
    private final EntitlementsProjection entitlements;
    private final PlanUsage planUsage;
    private final Clock clock;

    public OpeningStockService(NamedParameterJdbcTemplate jdbc, ProductService products,
                               StockDocumentService documents, EntitlementsProjection entitlements,
                               PlanUsage planUsage, Clock clock) {
        this.jdbc = jdbc;
        this.products = products;
        this.documents = documents;
        this.entitlements = entitlements;
        this.planUsage = planUsage;
        this.clock = clock;
    }

    /** What the file says about one SKU (first non-empty value of each column wins; later ones must agree). */
    private static final class Spec {
        final String sku;
        final int firstRow;
        String name = "";
        String gtin = "";
        String unit = "";
        String vat = "";
        String group = "";

        Spec(String sku, int firstRow) {
            this.sku = sku;
            this.firstRow = firstRow;
        }
    }

    private record Existing(UUID id, String baseUnit, boolean active) {
    }

    private record Line(int rowNo, String sku, String warehouse, String location, int quantity, BigDecimal unitCost,
                        String batchNo, LocalDate expiry) {
    }

    private static final class Issues {
        final List<Issue> list = new ArrayList<>();
        boolean truncated;
        int count;

        void add(int row, String column, String code, String message) {
            count++;
            if (list.size() >= MAX_ISSUES) {
                truncated = true;
                return;
            }
            list.add(new Issue(row, column, code, message));
        }
    }

    @Transactional
    public Report run(List<Row> rows, boolean dryRun, String idempotencyKey) {
        UUID company = Caller.companyId();
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        String hash = null;
        if (!dryRun) {
            if (!KEY.matcher(key).matches()) {
                throw new BadRequestException("X-Opening-Stock-Key is required to apply: 1 to 128 characters of "
                        + "A-Z a-z 0-9 . _ : -");
            }
            hash = sha256(JsonText.write(rows));
            // own lock namespace (first int): never collides with a lock another service takes in the same database
            jdbc.getJdbcTemplate().query("SELECT pg_advisory_xact_lock(?, hashtext(?))", rs -> {
            }, LOCK_NAMESPACE, company + ":" + key);
            List<Map<String, Object>> stored = jdbc.getJdbcTemplate().queryForList(
                    "SELECT report_json, request_hash FROM opening_stock_runs WHERE company_id = ? "
                            + "AND idempotency_key = ?", company, key);
            if (!stored.isEmpty()) {
                if (!hash.equals(stored.getFirst().get("request_hash"))) {
                    throw new ConflictException("IDEMPOTENCY_CONFLICT",
                            "Idempotency key already used for another file; use a new key.");
                }
                return JsonText.mapper().readValue((String) stored.getFirst().get("report_json"), Report.class);
            }
        }
        Map<String, Existing> existing = existingProducts(company, rows);
        Map<String, UUID> warehouses = warehouses(company, rows);
        Set<String> units = new HashSet<>(jdbc.getJdbcTemplate().queryForList("SELECT code FROM units", String.class));
        Map<String, String> gtinHolders = gtinHolders(company, rows);

        Issues issues = new Issues();
        Map<String, Spec> specs = new LinkedHashMap<>();
        Map<String, String> gtinInFile = new HashMap<>();
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int no = r.rowNo() == null ? i + 1 : r.rowNo();
            checkRow(no, r, existing, warehouses, units, gtinHolders, gtinInFile, specs, lines, issues);
        }
        for (Spec s : specs.values()) {
            if (!existing.containsKey(s.sku) && s.name.isEmpty()) {
                issues.add(s.firstRow, "name", "REQUIRED", "Nazwa jest wymagana dla nowego produktu " + s.sku);
            }
        }
        boolean binLocations = entitlements.forCompany(company).has(com.marianciuc.nexifly.commons.plan.PlanFeature.BIN_LOCATIONS);
        List<Line> resolved = resolveBatches(binLocations ? lines : withoutLocations(lines), issues, binLocations,
                defaultBatchesTaken(company, rows));
        checkValues(resolved, issues);
        int toCreate = (int) specs.keySet().stream().filter(k -> !existing.containsKey(k)).count();
        int present = specs.size() - toCreate;
        Set<String> targetWarehouses = new java.util.LinkedHashSet<>();
        resolved.forEach(l -> targetWarehouses.add(l.warehouse()));
        Integer max = targetWarehouses.isEmpty() ? null
                : entitlements.forCompany(company).max(PlanLimit.DOCUMENTS_PER_MONTH);
        int used = max == null ? 0 : planUsage.documentsThisMonth(company);
        boolean overLimit = max != null && used + targetWarehouses.size() > max;
        if (overLimit && dryRun) {
            issues.add(0, "", "PLAN_LIMIT_EXCEEDED", "Plan pozwala na " + max + " dokumentów w miesiącu, wykorzystano "
                    + used + ", import utworzy " + targetWarehouses.size() + ".");
        }
        if (!issues.list.isEmpty()) {
            return new Report(false, toCreate, present, lines.size(), List.of(), issues.list, issues.truncated);
        }
        if (dryRun) {
            return new Report(true, toCreate, present, lines.size(), List.of(), List.of(), false);
        }
        if (overLimit) {
            throw PlanErrors.limitExceeded(PlanLimit.DOCUMENTS_PER_MONTH, max, used);
        }
        Map<String, UUID> ids = new HashMap<>();
        existing.forEach((sku, e) -> ids.put(sku, e.id()));
        List<ProductInput> fresh = new ArrayList<>();
        for (Spec s : specs.values()) {
            if (!existing.containsKey(s.sku)) {
                fresh.add(new ProductInput(s.sku, s.name, blankToNull(s.gtin), s.group, null, null,
                        blankToNull(s.unit), blankToNull(s.vat), null, null, null, null, null));
            }
        }
        products.createPrevalidated(fresh).forEach(p -> ids.put(p.getSku(), p.getId()));
        List<String> numbers = post(resolved, ids);
        Report done = new Report(true, toCreate, present, lines.size(), numbers, List.of(), false);
        jdbc.getJdbcTemplate().update("INSERT INTO opening_stock_runs (company_id, idempotency_key, request_hash, "
                + "report_json, created_by) VALUES (?, ?, ?, ?, ?)", company, key, hash, JsonText.write(done),
                Caller.actor());
        return done;
    }

    // ------------------------------------------------------------------------------------------ validation

    private void checkRow(int no, Row r, Map<String, Existing> existing, Map<String, UUID> warehouses,
                          Set<String> units, Map<String, String> gtinHolders, Map<String, String> gtinInFile,
                          Map<String, Spec> specs, List<Line> lines, Issues issues) {
        String sku = text(r.sku());
        String name = text(r.name());
        if (sku.isEmpty()) {
            issues.add(no, "sku", "REQUIRED", "SKU jest wymagane.");
            return;
        }
        if (sku.length() > 64) {
            issues.add(no, "sku", "TOO_LONG", "SKU ma więcej niż 64 znaki.");
        }
        Existing known = existing.get(sku);
        if (known != null && !known.active()) {
            issues.add(no, "sku", "PRODUCT_ARCHIVED", "Produkt " + sku + " jest zarchiwizowany.");
        }
        Spec spec = specs.computeIfAbsent(sku, k -> new Spec(k, no));
        if (name.length() > 255) {
            issues.add(no, "name", "TOO_LONG", "Nazwa ma więcej niż 255 znaków.");
        }
        spec.name = agree(no, "name", spec.name, name, issues, sku);
        String group = text(r.group());
        if (group.length() > 128) {
            issues.add(no, "group", "TOO_LONG", "Grupa ma więcej niż 128 znaków.");
        }
        spec.group = agree(no, "group", spec.group, group, issues, sku);

        String unit = text(r.unit()).toLowerCase(Locale.ROOT);
        if (!unit.isEmpty()) {
            if (!units.contains(unit)) {
                issues.add(no, "unit", "UNKNOWN_UNIT", "Nieznana jednostka: " + unit);
            } else if (known != null && !unit.equals(known.baseUnit())) {
                issues.add(no, "unit", "UNIT_MISMATCH", "Produkt " + sku + " ma jednostkę bazową "
                        + known.baseUnit() + ", w pliku: " + unit);
            }
        }
        spec.unit = agree(no, "unit", spec.unit, unit, issues, sku);

        String vat = text(r.vat()).toUpperCase(Locale.ROOT);
        if (vat.endsWith("%")) {
            vat = vat.substring(0, vat.length() - 1).trim();
        }
        if (!vat.isEmpty() && !VAT_RATES.contains(vat)) {
            issues.add(no, "vat", "INVALID_VAT", "Stawka VAT musi być jedną z: 23, 8, 5, 0, ZW.");
        }
        spec.vat = agree(no, "vat", spec.vat, vat, issues, sku);

        String gtin = text(r.gtin()).replace(" ", "");
        if (known == null && !gtin.isEmpty()) {
            if (!Gtin.isValid(gtin)) {
                issues.add(no, "gtin", "GTIN_INVALID", "GTIN musi mieć 8, 12, 13 lub 14 cyfr i poprawną cyfrę kontrolną.");
            } else {
                String other = gtinInFile.putIfAbsent(gtin, sku);
                String holder = gtinHolders.get(gtin);
                if (other != null && !other.equals(sku)) {
                    issues.add(no, "gtin", "CONFLICT", "GTIN " + gtin + " jest już w pliku przy SKU " + other + ".");
                } else if (holder != null && !holder.equals(sku)) {
                    issues.add(no, "gtin", "CONFLICT", "GTIN " + gtin + " ma już aktywny produkt " + holder + ".");
                }
            }
            spec.gtin = agree(no, "gtin", spec.gtin, gtin, issues, sku);
        }

        stockLine(no, r, sku, warehouses, lines, issues);
    }

    private void stockLine(int no, Row r, String sku, Map<String, UUID> warehouses, List<Line> lines, Issues issues) {
        int before = issues.count;
        String qtyText = text(r.quantity());
        String costText = text(r.unitCost());
        int qty = 0;
        if (!qtyText.isEmpty()) {
            qty = quantity(no, qtyText, issues);
        }
        BigDecimal cost = BigDecimal.ZERO;
        if (!costText.isEmpty()) {
            cost = cost(no, costText, issues);
        }
        if (qty == 0 && cost.signum() > 0 && issues.count == before) {
            issues.add(no, "quantity", "INVALID_NUMBER", "Cena jednostkowa bez ilości.");
        }
        if (qty <= 0) {
            return;
        }
        String warehouse = text(r.warehouse());
        if (warehouse.isEmpty()) {
            issues.add(no, "warehouse", "REQUIRED", "Magazyn jest wymagany, gdy podano ilość.");
        } else if (!warehouses.containsKey(warehouse)) {
            issues.add(no, "warehouse", "UNKNOWN_WAREHOUSE", "Nieznany magazyn: " + warehouse);
        }
        String location = text(r.location());
        if (location.length() > 64) {
            issues.add(no, "location", "TOO_LONG", "Lokalizacja ma więcej niż 64 znaki.");
        }
        String batch = text(r.batchNo());
        if (batch.length() > 64) {
            issues.add(no, "batch_no", "TOO_LONG", "Numer partii ma więcej niż 64 znaki.");
        }
        LocalDate expiry = null;
        String expiryText = text(r.expiry());
        if (!expiryText.isEmpty()) {
            expiry = date(expiryText);
            if (expiry == null) {
                issues.add(no, "expiry", "INVALID_DATE", "Data ważności musi mieć postać rrrr-mm-dd lub dd.mm.rrrr.");
            }
        }
        lines.add(new Line(no, sku, warehouse, location, qty, cost, batch, expiry));
    }

    /**
     * A whole number: digits with optional space/NBSP thousands groups, optionally followed by {@code .} or
     * {@code ,} and one or two zeros. {@code 1.000} / {@code 1,000} is ambiguous and refused; 0 means "no stock".
     */
    private int quantity(int no, String raw, Issues issues) {
        String spaced = raw.replaceAll("[\\u00A0\\u202F\\s]+", " ").trim();
        if (spaced.contains(" ") && !GROUPED.matcher(spaced).matches()) {
            issues.add(no, "quantity", "INVALID_NUMBER", "Ilość „" + raw + "” ma niepoprawne grupy tysięcy (po spacji "
                    + "dokładnie trzy cyfry) albo nie jest liczbą.");
            return 0;
        }
        String v = stripSpaces(raw);
        if (AMBIGUOUS.matcher(v).matches()) {
            issues.add(no, "quantity", "INVALID_NUMBER", "Ilość „" + raw + "” jest niejednoznaczna (separator "
                    + "tysięcy czy ułamek?). Zapisz liczbę bez separatorów, np. 1000.");
            return 0;
        }
        if (!WHOLE.matcher(v).matches()) {
            boolean negative = v.startsWith("-");
            issues.add(no, "quantity", "INVALID_NUMBER", negative ? "Ilość nie może być ujemna."
                    : DECIMAL.matcher(v).matches() ? "Ilość musi być liczbą całkowitą (w jednostce bazowej)."
                    : "Ilość nie jest liczbą: " + raw);
            return 0;
        }
        String digits = v.replaceAll("[.,].*$", "").replaceFirst("^0+(?=\\d)", "");
        if (digits.length() > 9 || Long.parseLong(digits) > MAX_QUANTITY) {
            issues.add(no, "quantity", "INVALID_NUMBER", "Ilość jest zbyt duża.");
            return 0;
        }
        return Integer.parseInt(digits);
    }

    /**
     * Rows without a batch number get the default one; stock in several locations of one SKU/warehouse stays apart.
     * A generated number that an earlier import already used for the product in that warehouse gets a suffix
     * ({@code -2}, {@code -3} ...): merging into the old batch would silently drop the row's location. The same
     * query runs in the dry run and in the apply, so both name the batches alike.
     */
    private List<Line> resolveBatches(List<Line> lines, Issues issues, boolean binLocations, Set<String> taken) {
        String base = "BO-" + LocalDate.now(clock.withZone(NexlifyTime.ZONE)).format(STAMP);
        Map<String, Set<String>> locations = new HashMap<>();
        for (Line l : lines) {
            if (l.batchNo().isEmpty()) {
                locations.computeIfAbsent(l.sku() + "\u0000" + l.warehouse(), k -> new HashSet<>()).add(l.location());
            }
        }
        List<Line> out = new ArrayList<>(lines.size());
        Map<String, Integer> seen = new HashMap<>();
        for (Line l : lines) {
            String batch = l.batchNo();
            if (batch.isEmpty()) {
                batch = locations.get(l.sku() + "\u0000" + l.warehouse()).size() > 1 && !l.location().isEmpty()
                        ? withSuffix(base, l.location()) : base;
                String generated = batch;
                for (int n = 2; taken.contains(l.sku() + "\u0000" + l.warehouse() + "\u0000" + batch); n++) {
                    String suffix = "-" + n;
                    batch = generated.substring(0, Math.min(generated.length(), MAX_BATCH - suffix.length())) + suffix;
                }
            }
            String key = l.sku() + "\u0000" + l.warehouse() + "\u0000" + batch;
            Integer first = seen.putIfAbsent(key, l.rowNo());
            if (first != null) {
                issues.add(l.rowNo(), "batch_no", "CONFLICT", "SKU " + l.sku() + " ma w magazynie " + l.warehouse()
                        + " drugi wiersz z tą samą partią „" + batch + "” (pierwszy: wiersz " + first
                        + (binLocations ? "). Podaj różne numery partii."
                        : "). Plan nie obejmuje lokalizacji, więc lokalizacje z pliku są pomijane: scal wiersze albo "
                        + "podaj różne numery partii."));
            }
            out.add(new Line(l.rowNo(), l.sku(), l.warehouse(), l.location(), l.quantity(), l.unitCost(), batch,
                    l.expiry()));
        }
        return out;
    }

    /** A plan without BIN_LOCATIONS puts everything into the default location: the file's locations are dropped. */
    private static List<Line> withoutLocations(List<Line> lines) {
        return lines.stream().map(l -> new Line(l.rowNo(), l.sku(), l.warehouse(), "", l.quantity(), l.unitCost(),
                l.batchNo(), l.expiry())).toList();
    }

    private static String sha256(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String withSuffix(String base, String location) {
        String candidate = base + "-" + location;
        if (candidate.length() <= MAX_BATCH) {
            return candidate;
        }
        String hash = String.format("%07x", location.hashCode() & 0xfffffff);
        return candidate.substring(0, MAX_BATCH - 8) + "~" + hash;
    }

    /** The value columns are bounded: what passes here cannot overflow while posting. */
    private void checkValues(List<Line> lines, Issues issues) {
        Map<String, BigDecimal> perWarehouse = new HashMap<>();
        Map<String, Long> perProduct = new HashMap<>();
        for (Line l : lines) {
            BigDecimal gr = l.unitCost().movePointRight(2).setScale(0, RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(l.quantity()));
            if (gr.compareTo(MAX_VALUE_GR) >= 0) {
                issues.add(l.rowNo(), "unit_cost", "INVALID_NUMBER", "Wartość wiersza (ilość × cena) jest zbyt duża.");
                continue;
            }
            BigDecimal total = perWarehouse.merge(l.warehouse(), gr, BigDecimal::add);
            if (total.compareTo(MAX_VALUE_GR) >= 0) {
                issues.add(l.rowNo(), "unit_cost", "INVALID_NUMBER", "Wartość dokumentu dla magazynu " + l.warehouse()
                        + " jest zbyt duża.");
                perWarehouse.put(l.warehouse(), total.subtract(gr));
            }
            long qty = perProduct.merge(l.sku() + "\u0000" + l.warehouse(), (long) l.quantity(), Long::sum);
            if (qty > Integer.MAX_VALUE) {
                issues.add(l.rowNo(), "quantity", "INVALID_NUMBER", "Suma ilości SKU " + l.sku() + " w magazynie "
                        + l.warehouse() + " jest zbyt duża.");
            }
        }
    }

    private BigDecimal cost(int no, String raw, Issues issues) {
        if (AMBIGUOUS.matcher(stripSpaces(raw)).matches()) {
            issues.add(no, "unit_cost", "INVALID_NUMBER", "Cena „" + raw + "” jest niejednoznaczna (separator "
                    + "tysięcy czy ułamek?). Zapisz ją bez separatorów tysięcy, np. 1000 albo 1,0.");
            return BigDecimal.ZERO;
        }
        String v = stripSpaces(raw).replace(',', '.');
        if (!PLAIN_DECIMAL.matcher(v).matches()) {
            issues.add(no, "unit_cost", "INVALID_NUMBER", "Cena jednostkowa nie jest liczbą: " + raw);
            return BigDecimal.ZERO;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(v);
        } catch (NumberFormatException e) {
            issues.add(no, "unit_cost", "INVALID_NUMBER", "Cena jednostkowa nie jest liczbą: " + raw);
            return BigDecimal.ZERO;
        }
        if (value.signum() < 0) {
            issues.add(no, "unit_cost", "INVALID_NUMBER", "Cena jednostkowa nie może być ujemna.");
            return BigDecimal.ZERO;
        }
        if (value.stripTrailingZeros().scale() > 4) {
            issues.add(no, "unit_cost", "INVALID_NUMBER", "Cena jednostkowa: najwyżej 4 miejsca po przecinku.");
            return BigDecimal.ZERO;
        }
        if (value.precision() - value.scale() > MAX_COST_INTEGER_DIGITS) {
            issues.add(no, "unit_cost", "INVALID_NUMBER", "Cena jednostkowa ma zbyt wiele cyfr (najwyżej "
                    + MAX_COST_INTEGER_DIGITS + " przed przecinkiem).");
            return BigDecimal.ZERO;
        }
        return value.stripTrailingZeros().scale() < 0 ? value.setScale(0) : value.stripTrailingZeros();
    }

    private static LocalDate date(String raw) {
        for (DateTimeFormatter f : new DateTimeFormatter[]{ISO, DMY}) {
            try {
                return LocalDate.parse(raw, f);
            } catch (DateTimeParseException e) {
                // try the next format
            }
        }
        return null;
    }

    /** The value the SKU already has; the new value when it had none; a disagreement is a CONFLICT issue. */
    private static String agree(int no, String column, String current, String value, Issues issues, String sku) {
        if (value.isEmpty()) {
            return current;
        }
        if (current.isEmpty()) {
            return value;
        }
        if (!current.equals(value)) {
            issues.add(no, column, "CONFLICT", "SKU " + sku + " ma w pliku dwie różne wartości w kolumnie " + column
                    + ": „" + current + "” i „" + value + "”.");
        }
        return current;
    }

    // ------------------------------------------------------------------------------------------ apply

    private List<String> post(List<Line> lines, Map<String, UUID> ids) {
        Map<String, List<Line>> byWarehouse = new LinkedHashMap<>();
        lines.forEach(l -> byWarehouse.computeIfAbsent(l.warehouse(), k -> new ArrayList<>()).add(l));
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        List<String> numbers = new ArrayList<>();
        for (Map.Entry<String, List<Line>> e : byWarehouse.entrySet()) {
            List<StockDocLineInput> docLines = new ArrayList<>();
            for (Line l : e.getValue()) {
                docLines.add(new StockDocLineInput("l" + (docLines.size() + 1), ids.get(l.sku()).toString(), "", null,
                        null, null, l.batchNo(),
                        l.expiry() == null ? null : l.expiry().toString(), l.quantity(), l.unitCost().toPlainString(),
                        null, blankToNull(l.location())));
            }
            numbers.add(documents.postOpeningBalance(new StockDocInput(null, "PW", e.getKey(), null, null, null,
                    today.toString(), null, null, NOTE, docLines, List.of(), null, null)).number());
        }
        return numbers;
    }

    // ------------------------------------------------------------------------------------------ reads

    private Map<String, Existing> existingProducts(UUID company, List<Row> rows) {
        Set<String> skus = distinct(rows, Row::sku);
        Map<String, Existing> out = new HashMap<>();
        if (!skus.isEmpty()) {
            jdbc.query("SELECT id, sku, base_unit, status FROM products WHERE company_id = :c AND sku IN (:skus)",
                    new MapSqlParameterSource("c", company).addValue("skus", skus), rs -> {
                        out.put(rs.getString("sku"), new Existing(rs.getObject("id", UUID.class),
                                rs.getString("base_unit"), "ACTIVE".equals(rs.getString("status"))));
                    });
        }
        return out;
    }

    /** (sku, warehouse code, batch no) of the default-named batches ({@code BO-...}) the file's products already have. */
    private Set<String> defaultBatchesTaken(UUID company, List<Row> rows) {
        Set<String> skus = distinct(rows, Row::sku);
        Set<String> codes = distinct(rows, Row::warehouse);
        Set<String> out = new HashSet<>();
        if (!skus.isEmpty() && !codes.isEmpty()) {
            jdbc.query("SELECT p.sku, w.code, b.batch_no FROM batches b JOIN products p ON p.id = b.offer_id "
                            + "JOIN warehouses w ON w.id = b.warehouse_id WHERE b.seller_company_id = :c "
                            + "AND p.sku IN (:skus) AND w.code IN (:codes) AND b.batch_no LIKE 'BO-%'",
                    new MapSqlParameterSource("c", company).addValue("skus", skus).addValue("codes", codes), rs -> {
                        out.add(rs.getString("sku") + "\u0000" + rs.getString("code") + "\u0000"
                                + rs.getString("batch_no"));
                    });
        }
        return out;
    }

    private Map<String, UUID> warehouses(UUID company, List<Row> rows) {
        Set<String> codes = distinct(rows, Row::warehouse);
        Map<String, UUID> out = new HashMap<>();
        if (!codes.isEmpty()) {
            jdbc.query("SELECT id, code FROM warehouses WHERE owner_company_id = :c AND code IN (:codes)",
                    new MapSqlParameterSource("c", company).addValue("codes", codes), rs -> {
                        out.put(rs.getString("code"), rs.getObject("id", UUID.class));
                    });
        }
        return out;
    }

    private Map<String, String> gtinHolders(UUID company, List<Row> rows) {
        Set<String> gtins = new HashSet<>();
        distinct(rows, Row::gtin).forEach(g -> gtins.add(g.replace(" ", "")));
        Map<String, String> out = new HashMap<>();
        if (!gtins.isEmpty()) {
            jdbc.query("SELECT gtin, sku FROM products WHERE company_id = :c AND status = 'ACTIVE' AND gtin IN (:g)",
                    new MapSqlParameterSource("c", company).addValue("g", gtins), rs -> {
                        out.put(rs.getString("gtin"), rs.getString("sku"));
                    });
        }
        return out;
    }

    private static Set<String> distinct(Collection<Row> rows, java.util.function.Function<Row, String> column) {
        Set<String> out = new HashSet<>();
        for (Row r : rows) {
            String v = text(column.apply(r));
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static String stripSpaces(String raw) {
        return raw.replaceAll("[\\s\\u00A0\\u202F]", "");
    }

    private static String text(String raw) {
        return raw == null ? "" : raw.replace(' ', ' ').trim();
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }
}
