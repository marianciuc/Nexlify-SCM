package com.marianciuc.nexifly.users.kyb;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** KYB wire types: {@code platform/types.ts} (officer side) and {@code company/types.ts} (company side). */
public final class KybDtos {

    private KybDtos() {
    }

    // ------------------------------------------------------------------ stored JSON (verification_cases)

    /** One registry answer, stored once and rendered for both screens. */
    public record RegistryCheck(String registry, String state, String status, List<RegistryField> fields,
                                Instant checkedAt, String fieldKey, String value, boolean mono) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RegistryField(String key, String value, Boolean mono, Boolean mismatch) {
    }

    // ------------------------------------------------------------------ officer side (platform/types.ts)

    public record KybRegistryCheck(String registry, String state, List<RegistryField> fields, Instant checkedAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    /** {@code mime} / {@code sizeBytes} only when the file is stored (downloadable via the case, vault 37 §7). */
    public record KybDocument(String id, String type, String status, String fileName, String note, String mime,
                              Long sizeBytes) {
    }

    public record KybRiskFactor(String code, String label, int points) {
    }

    public record BlockingFlag(String code, String detail) {
    }

    public record KybDecision(Set<String> capabilities, String tier, LocalDate reverifyAt, String note, Instant decidedAt) {
    }

    public record KybRejection(String reason, String message, Instant decidedAt) {
    }

    public record KybInfoRequest(Set<String> documents, String message, Instant dueAt) {
    }

    public record KybCase(UUID id, UUID companyId, String companyName, String shortName, String nip,
                          Set<String> requestedCapabilities, String type, String status, Instant submittedAt,
                          Instant slaDueAt, String iban, boolean ibanWhitelisted, List<String> representatives,
                          List<KybRegistryCheck> registries, List<KybDocument> documents,
                          List<KybRiskFactor> riskFactors, BlockingFlag blockingFlag, KybDecision decision,
                          KybRejection rejection, KybInfoRequest infoRequest) {
    }

    public record KybQueueStats(long pending, long pendingUrgent, long verified7d, double verifiedDeltaPct,
                                long rejected7d, long rejectedDelta, long medianMinutes, double medianDeltaPct) {
    }

    /** PATCH /verification/cases/{id}/decision — approve or reject (map §2). */
    public record DecisionRequest(@NotBlank String decision, Set<String> capabilities, String tier, LocalDate reverifyAt,
                                  String comment, String reason) {
    }

    public record InfoRequestBody(@NotEmpty Set<String> documents, @NotBlank String message,
                                  @NotNull @Min(1) @Max(60) Integer dueInDays) {
    }

    // ------------------------------------------------------------------ company side (company/types.ts)

    public record CompanyRegistryResult(String registry, String state, String status, String fieldKey, String value,
                                        boolean mono, Instant checkedAt) {
    }

    /** {@code mime} and {@code sha256} are set when the file is stored (downloadable). */
    public record CompanyDocumentDto(String type, String status, String fileName, Long sizeBytes, Instant addedAt,
                                     String note, String mime, String sha256) {
    }

    public record CompanyInfoRequest(String message, Instant dueAt) {
    }

    /**
     * {@code requestedCapabilities} (WS-0): BUY/SELL a submission without a body would request; empty = the company
     * (registered warehouse-only) chooses them in {@code POST …/verification/submit}.
     */
    public record CompanyVerification(String status, Instant submittedAt, LocalDate validUntil,
                                      Instant reverificationDueAt, String rejectionReason,
                                      CompanyInfoRequest infoRequest, List<CompanyRegistryResult> registries,
                                      List<CompanyDocumentDto> documents, List<String> requestedCapabilities) {
    }

    public record UploadDocumentRequest(@NotBlank String type, @NotBlank String fileName,
                                        @NotNull @Positive @Max(10_485_760) Long sizeBytes) {
    }

    /**
     * Body of {@code POST /companies/me/verification/submit} (optional, WS-0): {@code capabilities} = {@code [BUY]} or
     * {@code [BUY, SELL]}; absent = the company's stored requested capabilities.
     */
    public record SubmitVerificationRequest(List<String> capabilities) {
    }
}
