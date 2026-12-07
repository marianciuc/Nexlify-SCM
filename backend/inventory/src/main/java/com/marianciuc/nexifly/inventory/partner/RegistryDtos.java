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
    public static final String REGISTRY_UNAVAILABLE = "REGISTRY_UNAVAILABLE";
    public static final String ENTITY_INACTIVE = "ENTITY_INACTIVE";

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
    public record IntegrationRecord(Boolean active, String legalName, IntegrationAddress address, String regon,
                                    String krs, @JsonProperty("statusVat") String vatStatus) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntegrationAddress(String street, String postalCode, String city) {
    }

    /** What the client hands to the service: already merged over the registries, no UI fields. */
    public record RegistryLookupResult(String result, String mode, String name, String street, String postalCode,
                                       String city, String regon, String krs, String vatStatus, String warning) {

        public static RegistryLookupResult unavailable(String mode) {
            return new RegistryLookupResult(UNAVAILABLE, mode, null, null, null, null, null, null, null,
                    REGISTRY_UNAVAILABLE);
        }

        public static RegistryLookupResult unavailable() {
            return unavailable(null);
        }
    }

    /**
     * {@code warning} (never an error code): {@code REGISTRY_UNAVAILABLE} - no registry answered, or the VAT white
     * list did not (so {@code vatStatus} is missing, not "not a payer"); {@code ENTITY_INACTIVE} - a business registry (not
     * the VAT white list, whose "active" only means "on the VAT register") reports the entity as closed (wins over the other one); {@code null} - nothing to flag. {@code mode}: MOCK when any
     * registry that contributed data was a mock, LIVE only when all were live.
     */
    public record RegistryLookupView(String result, String warning, String mode, String name, String street,
                                     String postalCode, String city, String regon, String krs, String vatStatus,
                                     boolean alreadyInDirectory, UUID existingCounterpartyId) {
    }
}
