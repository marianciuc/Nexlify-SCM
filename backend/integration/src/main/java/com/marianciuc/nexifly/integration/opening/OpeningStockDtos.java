package com.marianciuc.nexifly.integration.opening;

import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Wire types of {@code /api/v1/imports/opening-stock}; {@link Row}, {@link Issue} and {@link Report} mirror inventory's. */
public final class OpeningStockDtos {

    private OpeningStockDtos() {
    }

    /**
     * The file travels as {@code content} (CSV text) or {@code contentBase64} (bytes; CSV in {@code encoding}, e.g.
     * windows-1250, or an XLSX when {@code fileName} ends with .xlsx). {@code idempotencyKey} is required by apply.
     */
    public record FileInput(@Size(max = 255) String fileName, String content, String contentBase64, String encoding,
                            @Size(max = 128) String idempotencyKey) {
    }

    public record Row(Integer rowNo, String sku, String name, String gtin, String unit, String vat, String group,
                      String warehouse, String location, String quantity, String unitCost, String batchNo,
                      String expiry) {
    }

    public record Issue(int rowNo, String column, String code, String message) {
    }

    public record Report(boolean valid, int productsToCreate, int productsExisting, int stockLines,
                         List<String> documentNumbers, List<Issue> issues, boolean truncated) {
    }

    /** The stored job of an applied import; a repeat with the same key returns it unchanged. */
    public record ApplyResult(String jobId, String fileName, String status, Instant createdAt, Report report) {
    }
}
