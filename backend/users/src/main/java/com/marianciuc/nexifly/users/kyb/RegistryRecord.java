package com.marianciuc.nexifly.users.kyb;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Canonical registry record (vault 37 §3: integration → users). In this lane the record is produced by
 * {@link MockRegistry}; the real adapters belong to integration (WP-32).
 *
 * @param available false = registry did not answer (UNAVAILABLE, +15 points per registry)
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
        return iban != null && ibans.contains(normalizeIban(iban));
    }

    public String address() {
        return street + ", " + postalCode + " " + city;
    }

    public static String normalizeIban(String iban) {
        return iban == null ? "" : iban.replaceAll("\\s", "").toUpperCase();
    }
}
