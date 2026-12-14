package com.marianciuc.nexifly.users.kyb;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Registry facts a KYB case is scored on: the per-registry canonical records of integration's
 * {@code RegistryCheckCompleted} merged by {@link com.marianciuc.nexifly.users.kyb.registry.RegistryMerge}
 * (vault 37 §3; the adapters live in integration, ADR-030). {@code null} = no registry said it.
 *
 * @param unavailableRegistries registries that did not answer (UNAVAILABLE, +15 points each)
 */
public record RegistryRecord(
        String nip,
        boolean found,
        boolean active,
        String legalName,
        String legalForm,
        String street,
        String postalCode,
        String city,
        String regon,
        String krs,
        String pkd,
        LocalDate startDate,
        String statusVat,
        Set<String> ibans,
        List<String> representatives,
        Set<String> flags,
        boolean viesValid,
        Set<String> unavailableRegistries) {

    public boolean ibanWhitelisted(String iban) {
        return iban != null && ibans != null && ibans.contains(normalizeIban(iban));
    }

    public String address() {
        if (street == null && postalCode == null && city == null) {
            return null;
        }
        return (street == null ? "" : street + ", ") + (postalCode == null ? "" : postalCode + " ") + (city == null ? "" : city);
    }

    /** The VAT white list answered (its absence must not count as "IBAN not on the list"). */
    public boolean whiteListAnswered() {
        return unavailableRegistries == null || !unavailableRegistries.contains("VAT_WHITELIST");
    }

    public static String normalizeIban(String iban) {
        return iban == null ? "" : iban.replaceAll("\\s", "").toUpperCase();
    }
}
