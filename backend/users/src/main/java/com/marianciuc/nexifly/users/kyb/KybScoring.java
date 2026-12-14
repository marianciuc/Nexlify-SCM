package com.marianciuc.nexifly.users.kyb;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.users.domain.RiskTier;

/** KYB points and tier (vault 37 §5). Pure function — unit tested with the "Pomorze Bud" example (T-KYB-03). */
public final class KybScoring {

    private KybScoring() {
    }

    /** Input of a scoring run. */
    public record Input(String declaredName, String declaredPostalCode, Set<String> requestedCapabilities, String iban,
                        boolean euTrade, String applicantName, boolean powerOfAttorney, LocalDate today) {
    }

    public record Factor(String code, String label, int points) {
    }

    public record Result(int points, RiskTier tier, List<Factor> factors, Factor blockingFlag) {
        public List<String> flagCodes() {
            return factors.stream().filter(f -> f.points() > 0).map(Factor::code).toList();
        }
    }

    public static Result score(RegistryRecord r, Input in) {
        List<Factor> factors = new ArrayList<>();
        for (String unavailable : r.unavailableRegistries()) {
            factors.add(new Factor("REGISTRY_UNAVAILABLE", "Rejestr " + unavailable + " niedostępny", 15));
        }
        if (!r.found() || !r.active()) {
            factors.add(new Factor("REGISTRY_INACTIVE", "Podmiot nieaktywny w rejestrze", 100));
        }
        if (r.flags().contains("LIQUIDATION") || r.flags().contains("BANKRUPTCY") || r.flags().contains("RESTRUCTURING")) {
            factors.add(new Factor("LIQUIDATION_OR_INSOLVENCY", "Likwidacja lub upadłość w KRS", 100));
        }
        boolean vatActive = "Czynny".equalsIgnoreCase(r.statusVat());
        if (in.requestedCapabilities().contains("SELL") && !vatActive && r.statusVat() != null) {
            factors.add(new Factor("VAT_NOT_ACTIVE_SELLER", "Sprzedawca bez czynnego statusu VAT", 60));
        } else if (vatActive) {
            factors.add(new Factor("ACTIVE_VAT", "Czynny podatnik VAT", 0));
        }
        if (in.iban() != null && !in.iban().isBlank() && r.whiteListAnswered()) {
            if (r.ibanWhitelisted(in.iban())) {
                factors.add(new Factor("IBAN_WHITELISTED", "Rachunek na białej liście VAT", 0));
            } else {
                factors.add(new Factor("IBAN_NOT_WHITELISTED", "Rachunek spoza białej listy VAT", 30));
            }
        }
        if (in.declaredName() != null && r.legalName() != null && similarity(in.declaredName(), r.legalName()) < 0.8) {
            factors.add(new Factor("NAME_MISMATCH", "Nazwa różni się od rejestrowej", 30));
        }
        if (in.declaredPostalCode() != null && !in.declaredPostalCode().isBlank() && r.postalCode() != null
                && !in.declaredPostalCode().trim().equals(r.postalCode())) {
            factors.add(new Factor("ADDRESS_MISMATCH", "Kod pocztowy różni się od rejestrowego", 10));
        }
        if (r.startDate() != null && r.startDate().isAfter(in.today().minusMonths(12))) {
            factors.add(new Factor("YOUNG_COMPANY", "Działalność krótsza niż 12 miesięcy", 20));
        }
        boolean representative = in.applicantName() != null && r.representatives().stream()
                .anyMatch(rep -> rep.equalsIgnoreCase(in.applicantName().trim()));
        if (!representative && !in.powerOfAttorney() && !r.representatives().isEmpty()) {
            factors.add(new Factor("NOT_REPRESENTATIVE", "Wnioskodawca spoza reprezentacji, brak pełnomocnictwa", 30));
        }
        if (in.euTrade() && !r.viesValid()) {
            factors.add(new Factor("VIES_INVALID", "Numer VAT-UE nieważny w VIES", 20));
        }
        int points = factors.stream().mapToInt(Factor::points).sum();
        Factor blocking = factors.stream().filter(f -> f.points() >= 100).findFirst().orElse(null);
        return new Result(points, RiskTier.fromPoints(points), factors, blocking);
    }

    /** Token Jaccard similarity after normalising legal forms, case and quotes (stand-in for pg_trgm). */
    static double similarity(String a, String b) {
        Set<String> x = tokens(a);
        Set<String> y = tokens(b);
        if (x.isEmpty() && y.isEmpty()) {
            return 1;
        }
        Set<String> inter = new HashSet<>(x);
        inter.retainAll(y);
        Set<String> union = new HashSet<>(x);
        union.addAll(y);
        return (double) inter.size() / union.size();
    }

    private static Set<String> tokens(String s) {
        String n = s == null ? "" : s.toLowerCase(Locale.ROOT)
                .replaceAll("sp\\.\\s*z\\s*o\\.\\s*o\\.?|s\\.\\s*a\\.?|sp\\.\\s*j\\.?|sp\\.\\s*k\\.?", " ")
                .replaceAll("[\"'„”.,\\-]", " ");
        return Arrays.stream(n.split("\\s+")).filter(t -> !t.isBlank()).collect(Collectors.toSet());
    }
}
