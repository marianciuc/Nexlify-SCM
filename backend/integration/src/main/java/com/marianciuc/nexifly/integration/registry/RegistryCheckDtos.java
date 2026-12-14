package com.marianciuc.nexifly.integration.registry;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Wire types of {@code /api/v1/integration/registry-checks} and {@code /registry-lookups} (note 24 §7, note 37 §7). */
public final class RegistryCheckDtos {

    private RegistryCheckDtos() {
    }

    /**
     * @param purpose VERIFICATION (default) | RECHECK | MONITORING | BANK_CHANGE
     * @param rerun   re-run an existing check of the same case (officer recheck); without it the call is idempotent
     * @param refresh bypass the 24 h cache (monitoring)
     */
    public record CheckRequest(@NotNull UUID caseId, @NotNull UUID companyId,
                               @NotNull @Pattern(regexp = "\\d{10}") String nip, String iban, Boolean euTrade,
                               @Pattern(regexp = "VERIFICATION|RECHECK|MONITORING|BANK_CHANGE") String purpose,
                               Boolean rerun, Boolean refresh) {
        public boolean isRerun() {
            return Boolean.TRUE.equals(rerun);
        }

        public boolean isRefresh() {
            return Boolean.TRUE.equals(refresh);
        }

        public boolean isEuTrade() {
            return Boolean.TRUE.equals(euTrade);
        }
    }

    public record CheckAccepted(UUID checkId, UUID caseId, String status) {
    }

    public record CheckView(UUID checkId, UUID caseId, UUID companyId, String purpose, String status, String mode,
                            Instant requestedAt, Instant completedAt, List<RegistryResult> results) {
    }

    public record LookupRequest(@NotNull @Pattern(regexp = "\\d{10}") String nip, String iban) {
    }

    public record LookupView(String mode, List<RegistryResult> results) {
    }
}
