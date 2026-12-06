package com.marianciuc.nexifly.integration.importing;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Wire types of {@code frontend/src/api/company/types.ts} (ImportJob, ImportRowIssue, StartImportInput). */
public final class ImportDtos {

    private ImportDtos() {
    }

    public record IssueValue(String column, String value) {
    }

    public record ImportRowIssue(int row, String sku, String code, String column, String message, String hint,
                                 String detail, String fix, List<IssueValue> values) {
    }

    /**
     * {@code connectionId} / {@code connectionName} are null / empty for jobs without a connection (kind
     * OPENING_STOCK). {@code result} is the stored report of an OPENING_STOCK job (valid, counts, documentNumbers,
     * issues) and null for every other kind. {@code createdBy} is who started the job (e-mail, else user id);
     * null for jobs stored before it was recorded.
     */
    public record ImportJob(String id, String connectionId, String connectionName, String fileName, String kind,
                            Instant createdAt, String status, Integer totalRows, int created, int updated,
                            int skipped, int errorCount, int progress, boolean dryRun, String idempotencyKey,
                            List<ImportRowIssue> issues, String failureMessage, String correlationId,
                            Object result, String createdBy) {

        public ImportJob(String id, String connectionId, String connectionName, String fileName, String kind,
                         Instant createdAt, String status, Integer totalRows, int created, int updated, int skipped,
                         int errorCount, int progress, boolean dryRun, String idempotencyKey,
                         List<ImportRowIssue> issues, String failureMessage, String correlationId) {
            this(id, connectionId, connectionName, fileName, kind, createdAt, status, totalRows, created, updated,
                    skipped, errorCount, progress, dryRun, idempotencyKey, issues, failureMessage, correlationId, null,
                    null);
        }
    }

    /**
     * {@code StartImportInput}. The UI sends only metadata today ({@code TODO(api): multipart upload}); the file
     * itself travels as {@code content} (text) or {@code contentBase64} (bytes in {@code encoding}, e.g.
     * windows-1250). Without content the job is REJECTED with {@code IMPORT_CONTENT_MISSING}.
     */
    public record StartImportInput(
            @NotBlank String connectionId,
            @NotNull @Pattern(regexp = "OFFERS|RECEIPTS|ORDERS|PRICE|LOCATION") String kind,
            @NotBlank @Size(max = 255) String fileName,
            @PositiveOrZero long sizeBytes,
            Integer rows,
            @NotBlank @Size(max = 128) String idempotencyKey,
            boolean dryRun,
            String content,
            String contentBase64,
            String encoding) {
    }
}
