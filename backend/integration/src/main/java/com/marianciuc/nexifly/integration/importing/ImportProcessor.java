package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMappingRow;
import com.marianciuc.nexifly.integration.connection.ConnectionEn;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.connection.MappingProfileEn;
import com.marianciuc.nexifly.integration.connection.MappingStore;
import com.marianciuc.nexifly.integration.domain.ActingCompany;
import com.marianciuc.nexifly.integration.domain.DomainGateway;
import com.marianciuc.nexifly.integration.domain.DomainResult;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.RowValidator.ValidatedRow;
import com.marianciuc.nexifly.integration.support.Hashing;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Import pipeline of spec 24 §5: parse → map → validate → apply through the domain API row by row, with
 * three-level idempotency (file hash, row key, ExternalRef content hash) and row retry backoff. Resumable: a
 * worker that takes over an expired lease continues with the first PENDING/RETRYING row (T-INT-04).
 */
public class ImportProcessor {

    private static final Logger log = LoggerFactory.getLogger(ImportProcessor.class);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final TypeReference<Map<String, String>> MAP = new TypeReference<>() {
    };

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final ExternalRefRepository refs;
    private final ConnectionRepository connections;
    private final MappingStore mappings;
    private final DomainGateway gateway;
    private final IntegrationEvents events;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final JsonMapper json;
    private final IntegrationProperties.Import config;
    private final Sleeper sleeper;
    private final ImportParser parser;
    private final PriceAgreementResolver agreements;

    public ImportProcessor(ImportJobRepository jobs, ImportRowRepository rows, ExternalRefRepository refs,
                           ConnectionRepository connections, MappingStore mappings, DomainGateway gateway,
                           IntegrationEvents events, TransactionTemplate tx, Clock clock, JsonMapper json,
                           IntegrationProperties.Import config, Sleeper sleeper) {
        this.jobs = jobs;
        this.rows = rows;
        this.refs = refs;
        this.connections = connections;
        this.mappings = mappings;
        this.gateway = gateway;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
        this.json = json;
        this.config = config;
        this.sleeper = sleeper;
        this.parser = new ImportParser(json);
        this.agreements = new PriceAgreementResolver(refs, gateway, clock);
    }

    public void process(long jobId) {
        ImportJobEn job = jobs.findById(jobId).orElse(null);
        if (job == null || job.isTerminal()) {
            return;
        }
        ConnectionEn connection = connections.findById(job.getConnectionId()).orElseThrow();
        List<FieldMappingRow> mapping = mappingFor(job);
        if (ImportJobEn.RECEIVED.equals(job.getStatus()) || ImportJobEn.VALIDATING.equals(job.getStatus())) {
            job = validatePhase(job, connection, mapping);
            if (job.isTerminal()) {
                return;
            }
        }
        if (ImportJobEn.APPLYING.equals(job.getStatus())) {
            applyPhase(job, connection, mapping);
        }
    }

    private List<FieldMappingRow> mappingFor(ImportJobEn job) {
        if (!MappingStore.OFFERS.equals(job.getKind())) {
            return List.of();
        }
        Optional<MappingProfileEn> profile = mappings.latest(job.getConnectionId(), MappingStore.OFFERS);
        return profile.map(mappings::columns).orElse(RowValidator.DEFAULT_OFFER_MAPPING);
    }

    ImportJobEn validatePhase(ImportJobEn job, ConnectionEn connection, List<FieldMappingRow> mapping) {
        Instant now = clock.instant();
        job.setStatus(ImportJobEn.VALIDATING);
        job.setStartedAt(job.getStartedAt() == null ? now : job.getStartedAt());
        job.setProgress(10);
        job.setLeaseUntil(now.plus(LEASE));
        job = jobs.save(job);

        List<ValidatedRow> validated;
        try {
            if (EdifactOrders.isEdifact(job.getContent())) {
                validated = validateEdifact(job);
            } else {
                ImportParser.ParsedFile file = parser.parse(job.getFileName(), job.getContent(), separatorOf(job));
                if (file.rows().size() > config.maxRows()) {
                    throw new ImportParser.FileRejected("Plik ma " + file.rows().size() + " wierszy; limit to "
                            + config.maxRows() + ".");
                }
                if (file.rows().isEmpty()) {
                    throw new ImportParser.FileRejected("Plik nie zawiera wierszy danych.");
                }
                validated = RowValidator.validate(job.getKind(), file, mapping);
            }
        } catch (ImportParser.FileRejected e) {
            return finish(job, ImportJobEn.REJECTED, e.getMessage(), "IMPORT_FILE_REJECTED");
        }

        final long jobId = job.getId();
        List<ImportRowEn> entities = new ArrayList<>(validated.size());
        for (ValidatedRow v : validated) {
            ImportRowEn row = new ImportRowEn();
            row.setJobId(jobId);
            row.setRowNo(v.rowNo());
            row.setSku(truncate(v.sku(), 128));
            row.setRawJson(json.writeValueAsString(v.values()));
            if (v.valid()) {
                String normalized = json.writeValueAsString(v.normalized());
                String contentHash = Hashing.sha256Hex(normalized);
                row.setNormalizedJson(normalized);
                row.setContentHash(contentHash);
                row.setIdempotencyKey(Hashing.sha256Hex(connection.getId() + "|" + job.getKind() + "|" + v.sku()
                        + "|" + contentHash));
                row.setStatus(job.isDryRun() ? ImportRowEn.VALIDATED : ImportRowEn.PENDING);
            } else {
                row.setStatus(ImportRowEn.FAILED_VALIDATION);
                row.setErrorCode(v.error().code());
                row.setErrorColumn(v.error().column());
                row.setErrorMessage(v.error().message());
                row.setErrorDetail(v.error().detail());
            }
            entities.add(row);
        }
        ImportJobEn current = job;
        return tx.execute(status -> {
            rows.deleteAllInBatch(rows.findByJobIdOrderByRowNo(jobId));
            rows.saveAll(entities);
            current.setTotalRows(entities.size());
            current.setProgress(62);
            if (current.isDryRun()) {
                return finishInTx(current, null, null, null);
            }
            current.setStatus(ImportJobEn.APPLYING);
            return jobs.save(current);
        });
    }

    /**
     * EDIFACT ORDERS D96A (note 24 §5.4): each message becomes one ORDERS row; GTIN/GLN are resolved through the
     * connection's ExternalRef table before the row hash is taken, so a new mapping re-applies the order.
     */
    private List<ValidatedRow> validateEdifact(ImportJobEn job) {
        if (!"ORDERS".equals(job.getKind())) {
            throw new ImportParser.FileRejected("Komunikat EDIFACT ORDERS można zaimportować tylko jako zamówienia "
                    + "(rodzaj ORDERS), a nie " + job.getKind() + ".");
        }
        List<EdifactOrders.Message> messages = EdifactOrders.messages(job.getContent());
        if (messages.size() > config.maxRows()) {
            throw new ImportParser.FileRejected("Wymiana ma " + messages.size() + " komunikatów; limit to "
                    + config.maxRows() + ".");
        }
        UUID connectionId = job.getConnectionId();
        EdifactOrders.References lookup = (entity, externalId) -> refs
                .findById(new ExternalRefEn.Key(connectionId, entity, externalId))
                .map(ExternalRefEn::getInternalId)
                .filter(id -> !id.isBlank());
        ActingCompany acting = new ActingCompany(job.getCompanyId(), null, List.of(), List.of());
        EdifactOrders.OfferFinder offers = (gtin, sellerId) -> {
            String key = sellerId == null ? gtin : gtin + "@" + sellerId;
            Optional<String> cached = lookup.apply(EdifactOrders.REF_GTIN, key)
                    .or(() -> lookup.apply(EdifactOrders.REF_GTIN, gtin));
            if (cached.isPresent()) {
                return cached;
            }
            List<Map<String, Object>> found;
            try {
                found = gateway.offersByGtin(acting, gtin, sellerId);
            } catch (RuntimeException e) {
                log.warn("GTIN lookup {} for import job {} failed: {}", gtin, job.getId(), e.getMessage());
                throw new EdifactOrders.LookupFailed("Katalog nie odpowiedział na zapytanie o GTIN " + gtin + ".");
            }
            Optional<String> offerId = EdifactOrders.pickOffer(found, sellerId);
            offerId.ifPresent(id -> cacheGtin(connectionId, key, id));
            return offerId;
        };
        return EdifactOrders.validate(messages, lookup, offers, json);
    }

    /** ExternalRef GTIN cache: the next interchange with this GTIN (and seller) skips the catalog lookup. */
    private void cacheGtin(UUID connectionId, String key, String offerId) {
        ExternalRefEn ref = new ExternalRefEn();
        ref.setConnectionId(connectionId);
        ref.setEntity(EdifactOrders.REF_GTIN);
        ref.setExternalId(truncate(key, 128));
        ref.setInternalId(truncate(offerId, 64));
        ref.setContentHash(Hashing.sha256Hex(offerId));
        ref.setUpdatedAt(clock.instant());
        refs.save(ref);
    }

    void applyPhase(ImportJobEn job, ConnectionEn connection, List<FieldMappingRow> mapping) {
        List<ImportRowEn> pending = rows.findByJobIdAndStatusInOrderByRowNo(job.getId(),
                List.of(ImportRowEn.PENDING, ImportRowEn.RETRYING));
        ActingCompany acting = new ActingCompany(connection.getCompanyId(), null, List.of(),
                connection.capabilityList());
        int consecutiveUnavailable = 0;
        boolean retryBudgetSpent = false;
        int done = 0;
        for (int i = 0; i < pending.size(); i++) {
            ImportRowEn row = pending.get(i);
            Optional<ExternalRefEn> ref = refs.findById(
                    new ExternalRefEn.Key(connection.getId(), job.getKind(), row.getSku()));
            if (ref.isPresent() && ref.get().getContentHash().equals(row.getContentHash())) {
                row.setStatus(ImportRowEn.SKIPPED_DUPLICATE);
                rows.save(row);
            } else {
                String knownId = ref.map(ExternalRefEn::getInternalId).orElse(null);
                DomainResult result = callWithRetry(job, row, acting, !retryBudgetSpent, knownId);
                if (knownId != null && result.status() == DomainResult.Status.REJECTED
                        && "LOCATION_NOT_FOUND".equals(result.code())) {
                    // the linked location was removed in users: create it again instead of failing the row
                    result = callWithRetry(job, row, acting, !retryBudgetSpent, null);
                }
                switch (result.status()) {
                    case APPLIED -> {
                        consecutiveUnavailable = 0;
                        markApplied(job, connection, row, result);
                    }
                    case DUPLICATE -> {
                        consecutiveUnavailable = 0;
                        row.setStatus(ImportRowEn.SKIPPED_DUPLICATE);
                        rows.save(row);
                    }
                    case REJECTED -> {
                        consecutiveUnavailable = 0;
                        failRow(row, result.code(), columnFor(result.code(), mapping, row), result.detail());
                    }
                    case UNAVAILABLE -> {
                        retryBudgetSpent = true;
                        consecutiveUnavailable++;
                        failRow(row, IssueCatalog.DOMAIN_UNAVAILABLE, columnFor(null, mapping, row), result.detail());
                        if (consecutiveUnavailable >= config.unavailableThreshold()) {
                            for (ImportRowEn rest : pending.subList(i + 1, pending.size())) {
                                failRow(rest, IssueCatalog.DOMAIN_UNAVAILABLE, columnFor(null, mapping, rest),
                                        "Import przerwany: usługa domenowa niedostępna.");
                            }
                            log.warn("Import job {} failed: domain unavailable ({})", job.getId(), result.detail());
                            finish(job, ImportJobEn.FAILED, "Usługa domenowa jest niedostępna (" + result.detail()
                                    + "). Ponów import później.", "DOMAIN_UNAVAILABLE");
                            return;
                        }
                    }
                }
            }
            done++;
            if (done % 20 == 0 || i == pending.size() - 1) {
                job.setProgress(Math.min(99, 62 + (int) Math.round(38.0 * done / pending.size())));
                job.setLeaseUntil(clock.instant().plus(LEASE));
                job = jobs.save(job);
            }
        }
        finish(job, null, null, null);
    }

    private DomainResult callWithRetry(ImportJobEn job, ImportRowEn row, ActingCompany acting, boolean mayRetry,
                                       String knownInternalId) {
        Map<String, String> normalized = json.readValue(row.getNormalizedJson(), MAP);
        if (ReferenceDataValidator.LOCATION.equals(job.getKind()) && knownInternalId != null
                && !knownInternalId.isBlank()) {
            // LOCATION upsert: an already imported address code updates the same users location (no duplicate)
            normalized = new LinkedHashMap<>(normalized);
            normalized.put(DomainGateway.KNOWN_INTERNAL_ID, knownInternalId);
        }
        List<Duration> delays = config.retryDelays();
        DomainResult result;
        int attempt = 0;
        while (true) {
            row.setAttempts(row.getAttempts() + 1);
            result = applyOnce(job, row, acting, normalized);
            if (result.status() != DomainResult.Status.UNAVAILABLE || !mayRetry || attempt >= delays.size()) {
                return result;
            }
            row.setStatus(ImportRowEn.RETRYING);
            rows.save(row);
            job.setLeaseUntil(clock.instant().plus(LEASE).plus(delays.get(attempt)));
            jobs.save(job);
            sleeper.sleep(delays.get(attempt));
            attempt++;
        }
    }

    /** Contract-price rows first resolve buyer and offer (cached in ExternalRef); a lookup failure is the result. */
    private DomainResult applyOnce(ImportJobEn job, ImportRowEn row, ActingCompany acting, Map<String, String> n) {
        Map<String, String> normalized = n;
        if (PriceAgreementResolver.isAgreement(job.getKind(), n)) {
            PriceAgreementResolver.Resolution r = agreements.resolve(job.getConnectionId(), acting, n);
            if (r.failure() != null) {
                return r.failure();
            }
            normalized = r.normalized();
        }
        return gateway.apply(job.getKind(), acting, row.getSku(), normalized, row.getIdempotencyKey());
    }

    private void markApplied(ImportJobEn job, ConnectionEn connection, ImportRowEn row, DomainResult result) {
        tx.executeWithoutResult(status -> {
            row.setStatus(ImportRowEn.APPLIED);
            row.setOutcome(result.created() ? "CREATED" : "UPDATED");
            rows.save(row);
            ExternalRefEn ref = refs.findById(new ExternalRefEn.Key(connection.getId(), job.getKind(), row.getSku()))
                    .orElseGet(ExternalRefEn::new);
            ref.setConnectionId(connection.getId());
            ref.setEntity(job.getKind());
            ref.setExternalId(row.getSku());
            ref.setInternalId(result.internalId() != null ? truncate(result.internalId(), 64) : ref.getInternalId());
            ref.setContentHash(row.getContentHash());
            ref.setUpdatedAt(clock.instant());
            refs.save(ref);
        });
    }

    private void failRow(ImportRowEn row, String code, String column, String detail) {
        IssueCatalog.Texts t = IssueCatalog.texts(code, row.getSku(), null, null, detail);
        row.setStatus(ImportRowEn.FAILED_DOMAIN);
        row.setErrorCode(truncate(code, 64));
        row.setErrorColumn(column);
        row.setErrorMessage(t.message());
        row.setErrorDetail(t.detail());
        rows.save(row);
    }

    /** Points a domain error code at the file column the user has to fix. */
    String columnFor(String code, List<FieldMappingRow> mapping, ImportRowEn row) {
        String field = "externalSku";
        if (code != null) {
            if (code.contains("GTIN")) {
                field = "gtin";
            } else if (code.contains("PRICE") || code.contains("MARGIN")) {
                field = "netPrice";
            } else if (code.contains("MOQ")) {
                field = "moq";
            } else if (code.contains("WAREHOUSE")) {
                field = "warehouse";
            }
        }
        List<IssueValue> values = json.readValue(row.getRawJson(), new TypeReference<List<IssueValue>>() {
        });
        if (mapping.isEmpty()) {
            return ReferenceDataValidator.columnFor(code, values);
        }
        for (FieldMappingRow m : mapping) {
            if (m.field().equals(field)) {
                for (IssueValue v : values) {
                    if (v.column().equalsIgnoreCase(m.column())) {
                        return v.column();
                    }
                }
            }
        }
        return values.isEmpty() ? "" : values.getFirst().column();
    }

    private ImportJobEn finish(ImportJobEn job, String forcedStatus, String failureMessage, String reasonCode) {
        return tx.execute(status -> finishInTx(job, forcedStatus, failureMessage, reasonCode));
    }

    private ImportJobEn finishInTx(ImportJobEn job, String forcedStatus, String failureMessage, String reasonCode) {
        List<ImportRowEn> all = job.getId() == null ? List.of() : rows.findByJobIdOrderByRowNo(job.getId());
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int errors = 0;
        for (ImportRowEn r : all) {
            switch (r.getStatus()) {
                case ImportRowEn.APPLIED -> {
                    if ("CREATED".equals(r.getOutcome())) {
                        created++;
                    } else {
                        updated++;
                    }
                }
                case ImportRowEn.SKIPPED_DUPLICATE, ImportRowEn.VALIDATED -> skipped++;
                case ImportRowEn.FAILED_VALIDATION, ImportRowEn.FAILED_DOMAIN -> errors++;
                default -> { }
            }
        }
        job.setCreatedCount(created);
        job.setUpdatedCount(updated);
        job.setSkippedCount(skipped);
        job.setErrorCount(errors);
        if (!all.isEmpty()) {
            job.setTotalRows(all.size());
        }
        String finalStatus = forcedStatus != null ? forcedStatus
                : errors > 0 ? ImportJobEn.COMPLETED_WITH_ERRORS : ImportJobEn.COMPLETED;
        job.setStatus(finalStatus);
        job.setFailureMessage(failureMessage);
        job.setProgress(100);
        job.setLeaseUntil(null);
        job.setFinishedAt(clock.instant());
        ImportJobEn saved = jobs.save(job);
        if (ImportJobEn.REJECTED.equals(finalStatus) || ImportJobEn.FAILED.equals(finalStatus)) {
            events.importJobFailed(saved.getId(), saved.getCompanyId(), reasonCode, failureMessage);
        } else {
            events.importJobCompleted(saved.getId(), saved.getCompanyId(), saved.getKind(), created + updated + skipped,
                    errors);
        }
        return saved;
    }

    private String separatorOf(ImportJobEn job) {
        if (!MappingStore.OFFERS.equals(job.getKind())) {
            return null;
        }
        return mappings.latest(job.getConnectionId(), MappingStore.OFFERS).map(MappingProfileEn::getSeparator)
                .orElse(null);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
