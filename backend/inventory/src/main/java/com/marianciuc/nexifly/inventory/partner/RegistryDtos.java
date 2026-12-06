package com.marianciuc.nexifly.inventory.partner;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Wire shapes of the registry lookup: integration's answer (own copy, never imported) and the view for the UI. */
public final class RegistryDtos {

    public static final String FOUND = "FOUND";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String UNAVAILABLE = "UNAVAILABLE";

    private RegistryDtos() {
    }

    /** {@code POST /api/v1/integration/registry-lookups}. */
    public record LookupRequest(String nip) {
    }

    /** integration's {@code LookupView}: only what the directory needs. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntegrationLookup(String mode, List<IntegrationResult> results) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntegrationResult(String registry, String status, String mode, IntegrationRecord record,
                                    String error) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntegrationRecord(String legalName, IntegrationAddress address, String regon, String krs,
                                    @JsonProperty("statusVat") String vatStatus) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntegrationAddress(String street, String postalCode, String city) {
    }

    /** What the client hands to the service: already merged over the registries, no UI fields. */
    public record RegistryLookupResult(String result, String mode, String name, String street, String postalCode,
                                       String city, String regon, String krs, String vatStatus) {

        public static RegistryLookupResult unavailable() {
            return new RegistryLookupResult(UNAVAILABLE, null, null, null, null, null, null, null, null);
        }
    }

    /** {@code warning}: REGISTRY_UNAVAILABLE or null (not an error code). */
    public record RegistryLookupView(String result, String warning, String mode, String name, String street,
                                     String postalCode, String city, String regon, String krs, String vatStatus,
                                     boolean alreadyInDirectory, UUID existingCounterpartyId) {
    }
}
