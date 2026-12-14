package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.CreateConnectionInput;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.CreatedConnection;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMapping;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMappingRow;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.IntegrationConnection;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.IntegrationsSummary;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.MatchStats;
import com.marianciuc.nexifly.integration.connection.ConnectionDtos.RotateKeyInput;
import com.marianciuc.nexifly.integration.importing.ImportJobEn;
import com.marianciuc.nexifly.integration.importing.ImportJobRepository;
import com.marianciuc.nexifly.integration.importing.ImportRowRepository;
import com.marianciuc.nexifly.integration.importing.RowValidator;
import com.marianciuc.nexifly.integration.support.Actor;
import com.marianciuc.nexifly.integration.support.Hashing;
import com.marianciuc.nexifly.integration.webhook.WebhookDeliveryRepository;
import com.marianciuc.nexifly.integration.webhook.WebhookRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConnectionService {

    static final String LIVE_PREFIX = "nx_live_";
    static final int DEFAULT_RATE_LIMIT = 600;

    private final ConnectionRepository connections;
    private final MappingProfileRepository profiles;
    private final MappingStore mappings;
    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final WebhookRepository webhooks;
    private final WebhookDeliveryRepository deliveries;
    private final TenantGuard tenantGuard;
    private final Clock clock;

    public ConnectionService(ConnectionRepository connections, MappingProfileRepository profiles,
                             MappingStore mappings, ImportJobRepository jobs, ImportRowRepository rows,
                             WebhookRepository webhooks, WebhookDeliveryRepository deliveries,
                             TenantGuard tenantGuard, Clock clock) {
        this.connections = connections;
        this.profiles = profiles;
        this.mappings = mappings;
        this.jobs = jobs;
        this.rows = rows;
        this.webhooks = webhooks;
        this.deliveries = deliveries;
        this.tenantGuard = tenantGuard;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<IntegrationConnection> list() {
        return connections.findByCompanyIdOrderByCreatedAtDesc(Actor.companyId()).stream()
                .map(ConnectionService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public IntegrationConnection get(String id) {
        return toDto(owned(id));
    }

    /** DLG-808/809: the API key is generated here and returned exactly once; only its SHA-256 is stored. */
    @Transactional
    public CreatedConnection create(CreateConnectionInput input) {
        entitlements.forCompany(Actor.companyId()).requireFeature(com.marianciuc.nexifly.commons.plan.PlanFeature.API);
        CurrentUser user = Actor.user();
        String secret = LIVE_PREFIX + Hashing.randomToken(32);
        ConnectionEn c = new ConnectionEn();
        c.setId(UUID.randomUUID());
        c.setCompanyId(Actor.companyId());
        c.setName(input.name().trim());
        c.setType(input.type());
        c.setScopes(String.join(",", new LinkedHashSet<>(input.scopes())));
        c.setCapabilities(String.join(",", user.capabilities()));
        c.setKeyHash(Hashing.sha256Hex(secret));
        c.setKeyMask(LIVE_PREFIX + "…" + secret.substring(secret.length() - 4));
        c.setStatus(ConnectionEn.ACTIVE);
        c.setRateLimitPerMinute(DEFAULT_RATE_LIMIT);
        c.setCreatedAt(clock.instant());
        c.setCreatedBy(Actor.displayName());
        c.setCreatedByUserId(user.userId());
        ConnectionEn saved = connections.save(c);
        apiKeySync.publishAfterCommit(saved);
        return new CreatedConnection(toDto(saved), secret);
    }

    /** DLG-011: the key stops working at once. Idempotent. */
    @Transactional
    public IntegrationConnection revoke(String id) {
        ConnectionEn c = owned(id);
        if (c.isActive()) {
            c.setStatus(ConnectionEn.REVOKED);
            c.setRevokedAt(clock.instant());
            c.setPreviousKeyHash(null);
            c.setPreviousKeyExpiresAt(null);
        }
        apiKeySync.publishAfterCommit(c);
        return toDto(c);
    }

    /**
     * WS-0b: a new secret for the same connection (same scopes, history and mapping). The old key stops working at
     * once, or after {@code graceMinutes} so that an integration can switch over without downtime. Needs the plan
     * feature API like issuing; a revoked connection cannot be rotated.
     */
    @Transactional
    public CreatedConnection rotate(String id, RotateKeyInput input) {
        entitlements.forCompany(Actor.companyId()).requireFeature(com.marianciuc.nexifly.commons.plan.PlanFeature.API);
        ConnectionEn c = owned(id);
        if (!c.isActive()) {
            throw new ConflictException("CONNECTION_REVOKED", "Połączenie jest unieważnione.");
        }
        int grace = input == null || input.graceMinutes() == null ? 0 : input.graceMinutes();
        Instant now = clock.instant();
        String retired = c.getKeyHash();
        String secret = LIVE_PREFIX + Hashing.randomToken(32);
        String formerPrevious = c.getPreviousKeyHash();
        c.setKeyHash(Hashing.sha256Hex(secret));
        c.setKeyMask(LIVE_PREFIX + "…" + secret.substring(secret.length() - 4));
        c.setRotatedAt(now);
        if (grace > 0) {
            c.setPreviousKeyHash(retired);
            c.setPreviousKeyExpiresAt(now.plus(Duration.ofMinutes(grace)));
            apiKeySync.publishAfterCommit(c, formerPrevious == null ? new String[0] : new String[] {formerPrevious});
        } else {
            c.setPreviousKeyHash(null);
            c.setPreviousKeyExpiresAt(null);
            apiKeySync.publishAfterCommit(c, formerPrevious == null ? new String[] {retired}
                    : new String[] {retired, formerPrevious});
        }
        return new CreatedConnection(toDto(connections.save(c)), secret);
    }

    @Transactional(readOnly = true)
    public FieldMapping mapping(String id) {
        ConnectionEn c = owned(id);
        Optional<MappingProfileEn> profile = mappings.latest(c.getId(), MappingStore.OFFERS);
        Optional<ImportJobEn> last = lastOfferImport(c.getId());
        List<FieldMappingRow> columns = profile.map(mappings::columns).orElse(RowValidator.DEFAULT_OFFER_MAPPING);
        String fileName = last.map(ImportJobEn::getFileName).orElse(profile.map(MappingProfileEn::getFileName).orElse(""));
        int sampleRows = last.map(j -> j.getTotalRows() == null ? 0 : j.getTotalRows())
                .orElse(profile.map(MappingProfileEn::getSampleRows).orElse(0));
        return new FieldMapping(c.getId().toString(), fileName,
                profile.map(MappingProfileEn::getSeparator).orElse(";"),
                profile.map(MappingProfileEn::getEncoding).orElse("UTF-8"), sampleRows, columns, matchStats(last),
                profile.map(MappingProfileEn::getSavedAt).orElse(null));
    }

    /** SCR-808.01: a save is a new profile version; the match statistics are recomputed, not taken from the client. */
    @Transactional
    public FieldMapping saveMapping(String id, FieldMapping input) {
        ConnectionEn c = owned(id);
        if (input.connectionId() != null && !input.connectionId().isBlank()
                && !Objects.equals(input.connectionId(), c.getId().toString())) {
            throw new ValidationException("MAPPING_INVALID", "connectionId w treści nie zgadza się ze ścieżką.");
        }
        validateColumns(input.columns());
        int version = mappings.latest(c.getId(), MappingStore.OFFERS).map(p -> p.getVersion() + 1).orElse(1);
        MappingProfileEn p = new MappingProfileEn();
        p.setId(UUID.randomUUID());
        p.setConnectionId(c.getId());
        p.setEntity(MappingStore.OFFERS);
        p.setVersion(version);
        p.setFileName(input.fileName() == null ? "" : input.fileName());
        p.setSeparator(input.separator() == null || input.separator().isEmpty() ? ";" : input.separator());
        p.setEncoding(input.encoding() == null || input.encoding().isBlank() ? "UTF-8" : input.encoding());
        p.setSampleRows(Math.max(0, input.rows()));
        p.setColumnsJson(mappings.toJson(input.columns()));
        p.setSavedAt(clock.instant());
        profiles.save(p);
        return mapping(id);
    }

    static void validateColumns(List<FieldMappingRow> columns) {
        Set<String> fields = new HashSet<>();
        Set<String> cols = new HashSet<>();
        for (FieldMappingRow row : columns) {
            if (!fields.add(row.field())) {
                throw new ValidationException("MAPPING_INVALID", "Pole " + row.field() + " jest zmapowane dwa razy.");
            }
            if (!cols.add(row.column().trim().toLowerCase())) {
                throw new ValidationException("MAPPING_INVALID", "Kolumna " + row.column() + " jest użyta dwa razy.");
            }
        }
        if (!fields.contains("externalSku")) {
            throw new ValidationException("MAPPING_INVALID", "Mapowanie musi zawierać kolumnę SKU (externalSku).");
        }
    }

    @Transactional(readOnly = true)
    public IntegrationsSummary summary() {
        UUID companyId = Actor.companyId();
        List<ConnectionEn> all = connections.findByCompanyIdOrderByCreatedAtDesc(companyId);
        List<ConnectionEn> active = all.stream().filter(ConnectionEn::isActive).toList();
        Instant lastUsed = active.stream().map(ConnectionEn::getLastUsedAt).filter(Objects::nonNull)
                .max(Instant::compareTo).orElse(null);
        long delivered = 0;
        long finished = 0;
        for (Object[] row : deliveries.countByStatusSince(companyId, clock.instant().minus(Duration.ofDays(7)))) {
            String status = (String) row[0];
            long count = ((Number) row[1]).longValue();
            if ("DELIVERED".equals(status)) {
                delivered += count;
            }
            if (!"PENDING".equals(status)) {
                finished += count;
            }
        }
        double pct = finished == 0 ? 100.0 : BigDecimal.valueOf(delivered * 100.0 / finished)
                .setScale(1, RoundingMode.HALF_UP).doubleValue();
        return new IntegrationsSummary(active.size(), lastUsed, webhooks.countByCompanyId(companyId), pct);
    }

    private Optional<ImportJobEn> lastOfferImport(UUID connectionId) {
        return jobs.findFirstByConnectionIdAndKindAndDryRunFalseAndStatusInOrderByCreatedAtDesc(connectionId,
                MappingStore.OFFERS, List.of(ImportJobEn.COMPLETED, ImportJobEn.COMPLETED_WITH_ERRORS));
    }

    /** matched = updated offers, new = created, missing GTIN = rows the catalog did not know. */
    private MatchStats matchStats(Optional<ImportJobEn> last) {
        if (last.isEmpty()) {
            return new MatchStats(0, 0, 0, 0.0);
        }
        ImportJobEn job = last.get();
        int missing = (int) (rows.countByJobIdAndErrorCode(job.getId(), "GTIN_NOT_FOUND")
                + rows.countByJobIdAndErrorCode(job.getId(), "GTIN_INVALID"));
        int total = job.getTotalRows() == null ? 0 : job.getTotalRows();
        int ok = job.getUpdatedCount() + job.getCreatedCount() + job.getSkippedCount();
        double coverage = total == 0 ? 0.0 : BigDecimal.valueOf(ok * 100.0 / total)
                .setScale(1, RoundingMode.HALF_UP).doubleValue();
        return new MatchStats(job.getUpdatedCount() + job.getSkippedCount(), job.getCreatedCount(), missing, coverage);
    }

    private ConnectionEn owned(String id) {
        UUID uuid;
        try {
            uuid = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException("Resource not found");
        }
        return tenantGuard.requireOwned(connections.findById(uuid), ConnectionEn::getCompanyId);
    }

    static IntegrationConnection toDto(ConnectionEn c) {
        return new IntegrationConnection(c.getId().toString(), c.getName(), c.getType(), c.scopeList(), c.getKeyMask(),
                c.getLastUsedAt(), c.getStatus(), c.getCreatedAt(), c.getCreatedBy(), c.getRateLimitPerMinute(), c.getRotatedAt());
    }

    private com.marianciuc.nexifly.integration.plan.EntitlementsProjection entitlements;
    private ApiKeySync apiKeySync;

    /** WS-0b: setter injection as well; keeps the Redis entries in step with every key change. */
    @org.springframework.beans.factory.annotation.Autowired
    void setApiKeySync(ApiKeySync apiKeySync) {
        this.apiKeySync = apiKeySync;
    }

    /** WS-0: setter injection keeps the constructor signature (ArchUnit freeze store is keyed by it). */
    @org.springframework.beans.factory.annotation.Autowired
    void setEntitlements(com.marianciuc.nexifly.integration.plan.EntitlementsProjection entitlements) {
        this.entitlements = entitlements;
    }
}
