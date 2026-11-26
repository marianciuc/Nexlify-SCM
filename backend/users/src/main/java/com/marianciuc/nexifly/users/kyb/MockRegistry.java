package com.marianciuc.nexifly.users.kyb;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Deterministic registry mock (vault 37: "на стенде — моки"). Biała lista VAT, GUS REGON, KRS and VIES answers for
 * the demo NIPs below; any other valid NIP gets a clean, active record (IBANs ending in {@code 0000} are treated as
 * not whitelisted so the MISMATCH path can be demonstrated). Replace with the integration ACL when WP-32 lands.
 */
@Component
public class MockRegistry {

    public static final String NIP_NEXLIFY = "5252812355";
    public static final String NIP_BALTYK = "5833012343";
    public static final String NIP_AGROPOL = "7122903451";
    public static final String NIP_MEGATRADE = "7781405674";
    public static final String NIP_NOWAK = "9591183208";
    public static final String NIP_POMORZE = "5830000026";
    public static final String NIP_LIKWIDATOR = "2040000036";

    private final Clock clock;
    private final Map<String, RegistryRecord> fixtures;

    public MockRegistry(Clock clock) {
        this.clock = clock;
        LocalDate today = LocalDate.now(clock);
        this.fixtures = Map.of(
                NIP_NEXLIFY, rec(NIP_NEXLIFY, "Nexlify Platform sp. z o.o.", "sp. z o.o.", "ul. Wały Chrobrego 1", "70-500",
                        "Szczecin", "0000812345", today.minusYears(4), "PL61109010140000071219812874",
                        List.of("Vladimir Marianciuc")),
                NIP_BALTYK, rec(NIP_BALTYK, "Hurtownia Bałtyk sp. z o.o.", "sp. z o.o.", "ul. Długie Pobrzeże 12", "80-888",
                        "Gdańsk", "0000234567", today.minusYears(9), "PL27114020040000300201355387",
                        List.of("Marek Bałtycki", "Joanna Wiśniewska")),
                NIP_AGROPOL, rec(NIP_AGROPOL, "Agro-Pol S.A.", "S.A.", "ul. Rolnicza 7", "70-001", "Szczecin", "0000345678",
                        today.minusYears(12), "PL83101010230000261395123456",
                        List.of("Piotr Rolny", "Anna Zielińska")),
                NIP_MEGATRADE, rec(NIP_MEGATRADE, "Mega-Trade sp. z o.o.", "sp. z o.o.", "ul. Głogowska 210", "60-104",
                        "Poznań", "0000456789", today.minusYears(6), "PL10105000997603123456789123",
                        List.of("Tomasz Megowski")),
                NIP_NOWAK, rec(NIP_NOWAK, "Hurtownia Bracia Nowak sp. j.", "sp. j.", "ul. Przemysłowa 14", "26-600",
                        "Radom", "0000567890", today.minusYears(7), "PL61109010140000071219812875",
                        List.of("Jan Nowak", "Adam Nowak")),
                NIP_POMORZE, rec(NIP_POMORZE, "Pomorze Bud sp. z o.o.", "sp. z o.o.", "ul. Portowa 3", "81-350", "Gdynia",
                        "0000678901", today.minusMonths(8), "PL49102055581111123456789012",
                        List.of("Karol Pomorski")),
                NIP_LIKWIDATOR, new RegistryRecord(NIP_LIKWIDATOR, true, true, "Likwidator Trade sp. z o.o.", "sp. z o.o.",
                        "ul. Smutna 1", "00-001", "Warszawa", "146000000", "0000789012", "46.90.Z", today.minusYears(3),
                        "Czynny", Set.of("PL12105000997603123456780000"), List.of("Zenon Kowal"),
                        Set.of("LIQUIDATION"), true, Set.of()));
    }

    public RegistryRecord lookup(String nip) {
        RegistryRecord fixture = fixtures.get(nip);
        if (fixture != null) {
            return fixture;
        }
        return new RegistryRecord(nip, true, true, "Firma " + nip + " sp. z o.o.", "sp. z o.o.", "ul. Testowa 1", "00-950",
                "Warszawa", "14" + nip.substring(0, 7), "00009" + nip.substring(5), "46.90.Z",
                LocalDate.now(clock).minusYears(3), "Czynny", Set.of(), List.of(), Set.of(), true, Set.of());
    }

    /** Biała lista check of an IBAN against the record; unknown NIPs accept any IBAN not ending in 0000. */
    public boolean ibanWhitelisted(String nip, String iban) {
        String normalized = RegistryRecord.normalizeIban(iban);
        if (normalized.isEmpty()) {
            return false;
        }
        RegistryRecord fixture = fixtures.get(nip);
        if (fixture != null) {
            return fixture.ibans().contains(normalized);
        }
        return !normalized.endsWith("0000");
    }

    private static RegistryRecord rec(String nip, String name, String form, String street, String zip, String city,
                                      String krs, LocalDate start, String iban, List<String> reps) {
        return new RegistryRecord(nip, true, true, name, form, street, zip, city, "32" + nip.substring(0, 7), krs,
                "46.90.Z", start, "Czynny", Set.of(RegistryRecord.normalizeIban(iban)), reps, Set.of(), true, Set.of());
    }
}
