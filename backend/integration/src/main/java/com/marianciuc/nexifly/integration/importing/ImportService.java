package com.marianciuc.nexifly.integration.importing;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import com.marianciuc.nexifly.commons.context.TenantGuard;
import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.connection.ConnectionEn;
import com.marianciuc.nexifly.integration.connection.ConnectionRepository;
import com.marianciuc.nexifly.integration.events.IntegrationEvents;
import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportJob;
import com.marianciuc.nexifly.integration.importing.ImportDtos.ImportRowIssue;
import com.marianciuc.nexifly.integration.importing.ImportDtos.IssueValue;
import com.marianciuc.nexifly.integration.importing.ImportDtos.StartImportInput;
import com.marianciuc.nexifly.integration.support.Actor;
import com.marianciuc.nexifly.integration.support.Hashing;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ImportService {

    static final int MAX_ISSUES = 1000;
    private static final TypeReference<List<IssueValue>> VALUES = new TypeReference<>() {
    };

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final ConnectionRepository connections;
    private final TenantGuard tenantGuard;
    private final IntegrationEvents events;
    private final Clock clock;
    private final JsonMapper json;
    private final IntegrationProperties props;

    public ImportService(ImportJobRepository jobs, ImportRowRepository rows, ConnectionRepository connections,
                         TenantGuard tenantGuard, IntegrationEvents events, Clock clock, JsonMapper json,
                         IntegrationProperties props) {
        this.jobs = jobs;
        this.rows = rows;
        this.connections = connections;
        this.tenantGuard = tenantGuard;
        this.events = events;
        this.clock = clock;
        this.json = json;
        this.props = props;
    }

    public record StartResult(ImportJob job, boolean created) {
    }

    @Transactional
    public StartResult start(StartImportInput input) {
        UUID companyId = Actor.companyId();
        requireOwnConnection(input.connectionId());
        Optional<ImportJobEn> same = jobs.findByCompanyIdAndIdempotencyKey(companyId, input.idempotencyKey());
        if (same.isPresent()) {
            if ("OPENING_STOCK".equals(same.get().getKind())) {
                throw new ConflictException("IDEMPOTENCY_CONFLICT",
                        "Idempotency key already used by another import; use a new key.");
            }
            return new StartResult(toDto(same.get()), false);
        }
        ConnectionEn connection = tenantGuard.requireOwned(connections.findById(parseUuid(input.connectionId())),
                ConnectionEn::getCompanyId);
        if (!connection.isActive()) {
            throw new ConflictException("CONNECTION_REVOKED", "Połączenie jest unieważnione.");
        }
        if (!connection.scopeList().contains(input.kind())) {
            throw new ValidationException("IMPORT_SCOPE_NOT_ALLOWED",
                    "Połączenie nie ma uprawnienia " + input.kind() + ".");
        }
        String content = resolveContent(input);
        if (content != null && content.getBytes(StandardCharsets.UTF_8).length > props.importing().maxBytes()) {
            throw new DomainException("IMPORT_FILE_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE,
                    "Plik przekracza limit " + props.importing().maxBytes() / (1024 * 1024) + " MB.");
        }
        String sha = content == null ? null : Hashing.sha256Hex(content);
        if (sha != null) {
            Optional<ImportJobEn> sameFile = jobs.findByConnectionIdAndFileSha256AndDryRun(connection.getId(), sha,
                    input.dryRun());
            if (sameFile.isPresent()) {
                return new StartResult(toDto(sameFile.get()), false);
            }
        }
        ImportJobEn job = new ImportJobEn();
        job.setCompanyId(companyId);
        job.setCreatedBy(Actor.displayName());
        job.setConnectionId(connection.getId());
        job.setKind(input.kind());
        job.setFileName(input.fileName().trim());
        job.setSizeBytes(input.sizeBytes());
        job.setFileSha256(sha);
        job.setContent(content);
        job.setDryRun(input.dryRun());
        job.setIdempotencyKey(input.idempotencyKey());
        job.setTotalRows(input.rows());
        job.setCreatedAt(clock.instant());
        job.setCorrelationId(CorrelationId.currentOrNew().toString());
        if (content == null) {
            job.setStatus(ImportJobEn.REJECTED);
            job.setProgress(100);
            job.setFinishedAt(clock.instant());
            job.setFailureMessage("Brak treści pliku: prześlij zawartość CSV/JSON w polu content (lub contentBase64).");
        } else {
            job.setStatus(ImportJobEn.RECEIVED);
        }
        try {
            job = jobs.saveAndFlush(job);
        } catch (DataIntegrityViolationException race) {
            // A concurrent click with the same Idempotency-Key won the insert.
            return new StartResult(toDto(jobs.findByCompanyIdAndIdempotencyKey(companyId, input.idempotencyKey())
                    .orElseThrow(() -> race)), false);
        }
        if (content == null) {
            events.importJobFailed(job.getId(), companyId, "IMPORT_CONTENT_MISSING", job.getFailureMessage());
        }
        connection.setLastUsedAt(clock.instant());
        return new StartResult(toDto(job), true);
    }

    private static final int DEFAULT_LIST_LIMIT = 200;
    private static final int MAX_LIST_LIMIT = 1000;

    @Transactional(readOnly = true)
    public List<ImportJob> list(String connectionId, Integer limit) {
        UUID companyId = Actor.companyId();
        var page = org.springframework.data.domain.PageRequest.of(0,
                limit == null ? DEFAULT_LIST_LIMIT : Math.min(MAX_LIST_LIMIT, Math.max(1, limit)));
        var user = Actor.user();
        List<ImportJobEn> found;
        if (!user.hasRole("COMPANY_ADMIN") && !user.hasRole("INTEGRATION_CLIENT")) { // a warehouse supervisor
            found = jobs.findByCompanyIdAndKindOrderByCreatedAtDesc(companyId, "OPENING_STOCK", page);
        } else if (Actor.apiKeyConnectionId().isPresent()) { // an API key sees only the jobs of its own connection
            found = jobs.findByCompanyIdAndConnectionIdOrderByCreatedAtDesc(companyId,
                    Actor.apiKeyConnectionId().get(), page);
        } else if (connectionId == null || connectionId.isBlank()) {
            found = jobs.findByCompanyIdOrderByCreatedAtDesc(companyId, page);
        } else {
            found = jobs.findByCompanyIdAndConnectionIdOrderByCreatedAtDesc(companyId, parseUuid(connectionId), page);
        }
        Map<UUID, String> names = new HashMap<>();
        connections.findByCompanyIdOrderByCreatedAtDesc(companyId).forEach(c -> names.put(c.getId(), c.getName()));
        return found.stream().map(j -> toDto(j, names.get(j.getConnectionId()), List.of(), result(j))).toList();
    }

    @Transactional(readOnly = true)
    public ImportJob get(String jobId) {
        long id;
        try {
            id = Long.parseLong(jobId);
        } catch (NumberFormatException e) {
            throw new NotFoundException("Import job not found");
        }
        ImportJobEn job = tenantGuard.requireOwned(jobs.findById(id), ImportJobEn::getCompanyId);
        Actor.apiKeyConnectionId().ifPresent(own -> {
            if (!own.equals(job.getConnectionId())) {
                throw new NotFoundException("Import job not found");
            }
        });
        if (!"OPENING_STOCK".equals(job.getKind())) {
            var user = Actor.user();
            if (!user.hasRole("COMPANY_ADMIN") && !user.hasRole("INTEGRATION_CLIENT")) {
                throw new ForbiddenException("FORBIDDEN_ROLE", "Role not allowed to read this import job");
            }
        }
        return toDto(job);
    }

    /** WS-0b: an API key may start imports only on its own connection (a key of another connection is a 403). */
    private static void requireOwnConnection(String connectionId) {
        Actor.apiKeyConnectionId().ifPresent(own -> {
            if (!own.toString().equalsIgnoreCase(connectionId == null ? "" : connectionId.trim())) {
                throw new ForbiddenException("API_KEY_CONNECTION_MISMATCH",
                        "Klucz API działa tylko dla własnego połączenia.");
            }
        });
    }

    ImportJob toDto(ImportJobEn job) {
        String name = job.getConnectionId() == null ? ""
                : connections.findById(job.getConnectionId()).map(ConnectionEn::getName).orElse("");
        List<ImportRowIssue> issues = rows.findByJobIdAndStatusInOrderByRowNo(job.getId(),
                        List.of(ImportRowEn.FAILED_VALIDATION, ImportRowEn.FAILED_DOMAIN)).stream()
                .limit(MAX_ISSUES)
                .map(r -> IssueCatalog.issue(r.getRowNo(), r.getSku(), r.getErrorCode(), r.getErrorColumn(),
                        r.getErrorMessage(), r.getErrorDetail(), job.isDryRun(), json.readValue(r.getRawJson(), VALUES)))
                .toList();
        return toDto(job, name, issues, result(job));
    }

    /** The stored report of an opening-stock job, as JSON; null for the other kinds. */
    private Object result(ImportJobEn job) {
        return job.getResultJson() == null ? null : json.readTree(job.getResultJson());
    }

    /** List view: the UI reads issues only on the report screen (GET /imports/{id}), so lists carry none. */
    static ImportJob toDto(ImportJobEn job, String connectionName, List<ImportRowIssue> issues, Object result) {
        return new ImportJob(String.valueOf(job.getId()),
                job.getConnectionId() == null ? null : job.getConnectionId().toString(),
                connectionName == null ? "" : connectionName, job.getFileName(), job.getKind(), job.getCreatedAt(),
                job.getStatus(), job.getTotalRows(), job.getCreatedCount(), job.getUpdatedCount(),
                job.getSkippedCount(), job.getErrorCount(), job.getProgress(), job.isDryRun(),
                job.getIdempotencyKey(), issues, job.getFailureMessage(), job.getCorrelationId(), result,
                job.getCreatedBy());
    }

    static String resolveContent(StartImportInput input) {
        if (input.content() != null && !input.content().isEmpty()) {
            return input.content();
        }
        if (input.contentBase64() != null && !input.contentBase64().isEmpty()) {
            Charset charset;
            try {
                charset = input.encoding() == null || input.encoding().isBlank()
                        ? StandardCharsets.UTF_8 : Charset.forName(input.encoding().trim());
            } catch (IllegalArgumentException e) {
                throw new ValidationException("IMPORT_ENCODING_UNSUPPORTED", "Nieobsługiwane kodowanie " + input.encoding());
            }
            try {
                return new String(Base64.getDecoder().decode(input.contentBase64()), charset);
            } catch (IllegalArgumentException e) {
                throw new ValidationException("IMPORT_CONTENT_INVALID", "contentBase64 nie jest poprawnym Base64.");
            }
        }
        return null;
    }

    static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NotFoundException("Resource not found");
        }
    }
}
