package com.marianciuc.nexifly.users.kyb.registry;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Published language of the integration registry ACL as users reads it (note 37 §3/§8): request of
 * {@code POST /api/v1/integration/registry-checks}, payload of {@code integration-events / RegistryCheckCompleted},
 * answer of {@code POST /api/v1/integration/registry-lookups}. Unknown fields are ignored (tolerant reader).
 */
public final class RegistryApi {

    private RegistryApi() {
    }

    /** @param purpose VERIFICATION | RECHECK | MONITORING | BANK_CHANGE */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CheckRequest(UUID caseId, UUID companyId, String nip, String iban, boolean euTrade, String purpose,
                               boolean rerun, boolean refresh) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckAccepted(UUID checkId, UUID caseId, String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckCompleted(UUID checkId, UUID caseId, UUID companyId, String purpose, String mode, String status,
                                 Instant completedAt, List<Result> results) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Lookup(String mode, List<Result> results) {
    }

    /** @param status FOUND | NOT_FOUND | UNAVAILABLE */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(String registry, String status, String mode, Instant fetchedAt, Boolean cached, Record record,
                         String error) {
        public boolean found() {
            return "FOUND".equals(status) && record != null;
        }

        public boolean unavailable() {
            return "UNAVAILABLE".equals(status);
        }

        public boolean notFound() {
            return "NOT_FOUND".equals(status);
        }
    }

    /** Canonical {@code RegistryRecord} (null = this registry does not say). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Record(Boolean found, Boolean active, String legalName, String legalForm, Address address,
                         String regon, String krs, String pkd, LocalDate startDate, LocalDate endDate, String statusVat,
                         List<String> ibans, Boolean ibanAssigned, List<Representative> representatives,
                         List<String> flags, Boolean vatEuValid, String entityType) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Address(String street, String postalCode, String city) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Representative(String firstName, String lastName, String function) {
        public String fullName() {
            return ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
        }
    }
}
