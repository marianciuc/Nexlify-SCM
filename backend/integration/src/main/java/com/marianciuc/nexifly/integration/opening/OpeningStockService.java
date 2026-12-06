package com.marianciuc.nexifly.integration.opening;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.importing.ImportJobEn;
import com.marianciuc.nexifly.integration.importing.ImportJobRepository;
import com.marianciuc.nexifly.integration.importing.ImportParser;
import com.marianciuc.nexifly.integration.importing.ImportParser.FileRejected;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedFile;
import com.marianciuc.nexifly.integration.importing.ImportParser.ParsedRow;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.ApplyResult;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.FileInput;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.Report;
import com.marianciuc.nexifly.integration.opening.OpeningStockDtos.Row;
import com.marianciuc.nexifly.integration.support.Actor;
import com.marianciuc.nexifly.integration.support.Hashing;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.marianciuc.nexifly.commons.error.ConflictException;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Opening-stock import without a connection: parses the CSV/XLSX and hands the rows to inventory with the CALLER's
 * JWT (so tenant, roles and plan limits apply to the user, never the system identity). inventory validates and
 * applies in one transaction; here only an applied import leaves an {@code import_jobs} row.
 */
@Service
public class OpeningStockService {

    public static final String KIND = "OPENING_STOCK";
    /** What an idempotency key may contain: safe in a header, in a log line and in a lock name. */
    static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    static final int MAX_ROWS = XlsxReader.MAX_DATA_ROWS;
    private static final Set<String> HEADERS = Set.of("sku", "name", "gtin", "unit", "vat", "group", "warehouse",
            "location", "quantity", "unit_cost", "batch_no", "expiry");

    private final InventoryOpeningStockClient inventory;
    private final ImportJobRepository jobs;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final IntegrationProperties props;
    private final ImportParser parser;

    public OpeningStockService(InventoryOpeningStockClient inventory, ImportJobRepository jobs, JsonMapper json,
                               Clock clock, IntegrationProperties props, PlatformTransactionManager txManager) {
        this.inventory = inventory;
        this.jobs = jobs;
        this.tx = new TransactionTemplate(txManager);
        this.json = json;
        this.clock = clock;
        this.props = props;
        this.parser = new ImportParser(json);
    }

    /** Dry run in inventory: nothing is stored anywhere. */
    public Report validate(FileInput input) {
        return forward(true, rows(input), null);
    }

    /**
     * Applies the file. A valid file leaves a COMPLETED job (kind OPENING_STOCK, no connection, the report as its
     * result); the same key of the same company returns that job without calling inventory again. A file with
     * issues stores nothing: the result carries the report with {@code valid=false} and no job id.
     */
    /**
     * No transaction, lock or connection is held while inventory works: a short read of the stored job, the call, a
     * short transaction that stores the job. inventory is idempotent by the same key, so two concurrent requests
     * cannot post twice; when both reach the store, the unique key makes the later one return the stored job.
     */
    public ApplyResult apply(FileInput input, String headerKey) {
        String key = input.idempotencyKey() != null && !input.idempotencyKey().isBlank()
                ? input.idempotencyKey().trim() : headerKey == null ? "" : headerKey.trim();
        if (!KEY.matcher(key).matches()) {
            throw new BadRequestException("idempotencyKey is required: 1 to 128 characters of A-Z a-z 0-9 . _ : -");
        }
        UUID company = Actor.companyId();
        List<Row> rows = rows(input);
        String hash = Hashing.sha256Hex(json.writeValueAsString(rows));
        Optional<ImportJobEn> same = jobs.findByCompanyIdAndIdempotencyKey(company, key);
        if (same.isPresent()) {
            return stored(same.get(), hash);
        }
        Report report = forward(false, rows, key);
        if (!report.valid()) {
            return new ApplyResult(null, fileName(input), "REJECTED", null, report);
        }
        ImportJobEn job = new ImportJobEn();
        job.setCompanyId(company);
        job.setCreatedBy(Actor.displayName());
        job.setKind(KIND);
        job.setFileName(fileName(input));
        job.setSizeBytes(size(input));
        job.setFileSha256(hash);
        job.setDryRun(false);
        job.setIdempotencyKey(key);
        job.setStatus(ImportJobEn.COMPLETED);
        job.setTotalRows(rows.size());
        job.setCreatedCount(report.productsToCreate());
        job.setUpdatedCount(report.productsExisting());
        job.setProgress(100);
        job.setResultJson(json.writeValueAsString(report));
        job.setCorrelationId(CorrelationId.currentOrNew().toString());
        job.setCreatedAt(clock.instant());
        job.setStartedAt(job.getCreatedAt());
        job.setFinishedAt(job.getCreatedAt());
        try {
            return stored(tx.execute(status -> jobs.saveAndFlush(job)), hash);
        } catch (DataIntegrityViolationException race) {
            // a concurrent request with the same key stored its job first
            return stored(jobs.findByCompanyIdAndIdempotencyKey(company, key).orElseThrow(() -> race), hash);
        }
    }

    /** The stored job of this key; another kind of job or another file under the key is a 409. */
    private ApplyResult stored(ImportJobEn job, String hash) {
        if (!KIND.equals(job.getKind()) || !hash.equals(job.getFileSha256())) {
            throw new ConflictException("IDEMPOTENCY_CONFLICT",
                    "Idempotency key already used by another import or another file; use a new key.");
        }
        Report report = job.getResultJson() == null ? null : json.readValue(job.getResultJson(), Report.class);
        return new ApplyResult(String.valueOf(job.getId()), job.getFileName(), job.getStatus(), job.getCreatedAt(),
                report);
    }

    // ------------------------------------------------------------------------------------------ inventory

    private Report forward(boolean dryRun, List<Row> rows, String key) {
        InventoryOpeningStockClient.Response res = inventory.send(dryRun, json.writeValueAsString(Map.of("rows", rows)), key);
        if (res.status() == 0 || res.status() >= 500) {
            // a timeout or a 5xx may have come after inventory committed: the outcome of an apply is unknown
            throw new DomainException(ErrorCodes.DEPENDENCY_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE, dryRun
                    ? "inventory is unavailable"
                    : "inventory did not answer: the outcome of the import is unknown. Repeat the request with the same "
                    + "idempotencyKey: it is safe, an import that was applied is returned instead of applied twice.");
        }
        JsonNode node = parse(res.body());
        if ((res.status() == 200 || res.status() == 422) && node != null && node.has("valid") && node.has("issues")) {
            return json.treeToValue(node, Report.class);
        }
        // a problem document of inventory (402 plan limit, 403, 400 ...): the same code and status for the caller
        String code = node == null ? null : node.path("code").asString(null);
        HttpStatus status = ErrorCodes.DEPENDENCY_UNAVAILABLE.equals(code) ? HttpStatus.SERVICE_UNAVAILABLE
                : HttpStatus.resolve(res.status()) == null ? HttpStatus.BAD_GATEWAY : HttpStatus.resolve(res.status());
        // a problem without a code gets the code of its status; DEPENDENCY_UNAVAILABLE only ever travels with 503
        int http = status.value();
        DomainException e = new DomainException(code == null || code.isBlank() ? ErrorCodes.forStatus(http) : code,
                HttpStatus.valueOf(http),
                node == null ? "inventory answered " + res.status() : node.path("detail").asString("inventory answered "
                        + res.status()));
        for (String extra : List.of("limit", "max", "current")) {
            if (node != null && node.has(extra)) {
                e.withProperty(extra, node.get(extra).isNumber() ? node.get(extra).numberValue() : node.get(extra).asString());
            }
        }
        throw e;
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------ file

    /** The rows of the file in inventory's shape; every file-level problem is IMPORT_FILE_REJECTED (422). */
    List<Row> rows(FileInput input) {
        try {
            ParsedFile file = read(input);
            Set<String> headers = new HashSet<>();
            for (String h : file.headers()) {
                String n = normalize(h);
                if (!n.isEmpty() && !headers.add(n)) {
                    throw new FileRejected("Kolumna „" + n + "” występuje w nagłówku więcej niż raz (wielkość liter "
                            + "i odstępy nie mają znaczenia).");
                }
            }
            for (String required : List.of("sku", "name")) {
                if (!headers.contains(required)) {
                    throw new FileRejected("Brak kolumny " + required + " w wierszu nagłówka.");
                }
            }
            List<Row> rows = new ArrayList<>();
            long chars = 0;
            for (ParsedRow parsed : file.rows()) {
                Map<String, String> v = new java.util.HashMap<>();
                for (var cell : parsed.values().entrySet()) { // CSV and XLSX alike: logical size before JSON
                    int length = cell.getValue() == null ? 0 : cell.getValue().length();
                    if (length > XlsxReader.MAX_CELL_CHARS) {
                        throw new FileRejected("Wartość w wierszu " + parsed.rowNo() + ", kolumna „" + cell.getKey()
                                + "”, ma więcej niż " + XlsxReader.MAX_CELL_CHARS + " znaków.");
                    }
                    chars += length;
                }
                if (chars > XlsxReader.MAX_SHEET_CHARS) {
                    throw new FileRejected("Plik zawiera więcej niż " + XlsxReader.MAX_SHEET_CHARS / (1024 * 1024)
                            + " MB tekstu.");
                }
                parsed.values().forEach((k, value) -> v.putIfAbsent(normalize(k), value == null ? "" : value.trim()));
                if (v.entrySet().stream().noneMatch(e -> HEADERS.contains(e.getKey()) && !e.getValue().isBlank())) {
                    continue;
                }
                rows.add(new Row(parsed.rowNo(), v.get("sku"), v.get("name"), v.get("gtin"), v.get("unit"),
                        v.get("vat"), v.get("group"), v.get("warehouse"), v.get("location"), v.get("quantity"),
                        v.get("unit_cost"), v.get("batch_no"), v.get("expiry")));
                if (rows.size() > MAX_ROWS) {
                    throw new FileRejected("Plik ma więcej niż " + MAX_ROWS + " wierszy danych.");
                }
            }
            if (rows.isEmpty()) {
                throw new FileRejected("Plik nie zawiera wierszy danych.");
            }
            return rows;
        } catch (FileRejected e) {
            throw new ValidationException("IMPORT_FILE_REJECTED", e.getMessage());
        }
    }

    private ParsedFile read(FileInput input) {
        boolean xlsx = input.fileName() != null && input.fileName().toLowerCase(Locale.ROOT).endsWith(".xlsx");
        byte[] bytes = bytes(input);
        if (xlsx) {
            if (bytes == null) {
                throw new FileRejected("Plik XLSX należy przesłać w polu contentBase64.");
            }
            return XlsxReader.read(bytes);
        }
        String text;
        if (input.content() != null && !input.content().isEmpty()) {
            text = input.content();
        } else if (bytes != null) {
            text = new String(bytes, charset(input.encoding()));
        } else {
            throw new FileRejected("Brak treści pliku: prześlij zawartość CSV w polu content (lub contentBase64).");
        }
        return parser.parse(input.fileName(), text, null);
    }

    /** Decoded {@code contentBase64}, or null when absent; the size limit of the import module applies. */
    private byte[] bytes(FileInput input) {
        if (input.contentBase64() == null || input.contentBase64().isEmpty()) {
            checkSize(input.content() == null ? 0 : input.content().getBytes(StandardCharsets.UTF_8).length);
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(input.contentBase64());
        } catch (IllegalArgumentException e) {
            throw new ValidationException("IMPORT_CONTENT_INVALID", "contentBase64 nie jest poprawnym Base64.");
        }
        checkSize(bytes.length);
        return bytes;
    }

    private void checkSize(long size) {
        if (size > props.importing().maxBytes()) {
            throw new DomainException("IMPORT_FILE_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE,
                    "Plik przekracza limit " + props.importing().maxBytes() / (1024 * 1024) + " MB.");
        }
    }

    private static Charset charset(String encoding) {
        if (encoding == null || encoding.isBlank()) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(encoding.trim());
        } catch (IllegalArgumentException e) {
            throw new ValidationException("IMPORT_ENCODING_UNSUPPORTED", "Nieobsługiwane kodowanie " + encoding);
        }
    }

    private static String fileName(FileInput input) {
        return input.fileName() == null || input.fileName().isBlank() ? "opening-stock" : input.fileName().trim();
    }

    private static long size(FileInput input) {
        if (input.contentBase64() != null) {
            return Base64.getDecoder().decode(input.contentBase64()).length;
        }
        return input.content() == null ? 0 : input.content().getBytes(StandardCharsets.UTF_8).length;
    }

    static String normalize(String header) {
        return header == null ? "" : header.replace("﻿", "").trim().toLowerCase(Locale.ROOT)
                .replaceAll("[\\s-]+", "_");
    }
}
