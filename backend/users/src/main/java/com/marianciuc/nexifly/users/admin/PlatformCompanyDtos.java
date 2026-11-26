package com.marianciuc.nexifly.users.admin;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;

/** {@code platform/companies-types.ts}. Optional TS fields ({@code x?:}) are omitted when absent. */
public final class PlatformCompanyDtos {

    private PlatformCompanyDtos() {
    }

    public record CompanyBlock(String reason, String note, Instant blockedAt, String blockedBy) {
    }

    public record CompanyStaffMember(UUID id, String name, String role, Instant lastLoginAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CompanyKybEvent(UUID id, String kind, Instant at, String by, Set<String> capabilities, Instant dueAt,
                                  Boolean open, String note) {
    }

    public record PlatformCompany(
            UUID id, String name, String nip,
            @JsonInclude(JsonInclude.Include.NON_NULL) String krs,
            @JsonInclude(JsonInclude.Include.NON_NULL) String regon,
            String city, List<String> capabilities, String kybStatus, String kybRisk, Instant kybCheckedAt,
            LocalDate reverifyAt, String buyerTier, Integer buyerScore, Integer sellerScore, int orders90d,
            int ordersInReview, int disputesTotal, int disputesOpen, List<CompanyStaffMember> staff,
            List<CompanyKybEvent> kybHistory,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID kybCaseId,
            @JsonInclude(JsonInclude.Include.NON_NULL) CompanyBlock block) {
    }

    public record CompaniesStats(long total, long sellers, long reverificationDue30d, long blocked, long active) {
    }

    public record BlockCompanyRequest(@NotBlank String reason, @NotBlank String note) {
    }

    public record UnblockCompanyRequest(@NotBlank String note) {
    }
}
