package com.marianciuc.nexifly.integration.connection;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Wire types of {@code frontend/src/api/company/types.ts} (integrations part). */
public final class ConnectionDtos {

    private ConnectionDtos() {
    }

    public record IntegrationConnection(String id, String name, String type, List<String> scopes, String keyMask,
                                        Instant lastUsedAt, String status, Instant createdAt, String createdBy,
                                        int rateLimitPerMinute, Instant rotatedAt) {
    }

    /** WS-0b: {@code graceMinutes} keeps the replaced key working for that long (0 = it stops now). */
    public record RotateKeyInput(@Min(0) @Max(1440) Integer graceMinutes) {
    }

    public record CreateConnectionInput(
            @NotBlank @Size(max = 128) String name,
            @NotNull @Pattern(regexp = "CSV_API|JSON_API|CSV") String type,
            @NotEmpty List<@Pattern(regexp = "OFFERS|RECEIPTS|ORDERS|PRICE|LOCATION") String> scopes) {
    }

    public record CreatedConnection(IntegrationConnection connection, String secret) {
    }

    public record IntegrationsSummary(long activeKeys, Instant lastUsedAt, long webhooks, double deliveredPct) {
    }

    public record FieldMappingRow(
            @NotBlank String column,
            @NotNull @Pattern(regexp = "externalSku|offerName|gtin|netPrice|moq|warehouse|category") String field,
            @Pattern(regexp = "single|catalogCheck|decimalComma|integer|warehouseCode") String rule,
            String example) {
    }

    public record MatchStats(int matched, int newOffers, int missingGtin, double coveragePct) {
    }

    public record FieldMapping(String connectionId, String fileName, String separator, String encoding, int rows,
                               @NotNull @Valid List<FieldMappingRow> columns, MatchStats match, Instant savedAt) {
    }
}
