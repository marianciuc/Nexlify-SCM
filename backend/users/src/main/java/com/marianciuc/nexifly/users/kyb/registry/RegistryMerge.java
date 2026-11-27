package com.marianciuc.nexifly.users.kyb.registry;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.users.kyb.RegistryRecord;

/**
 * Folds the per-registry answers of a {@code RegistryCheckCompleted} into the single record KYB scoring works on
 * (note 37 §5). Precedence: REGON for identity (name, address, PKD, start date), KRS / CEIDG for legal form,
 * representation and insolvency flags, the VAT white list for VAT status and accounts, VIES for the EU number.
 * Unanswered registries end up in {@link RegistryRecord#unavailableRegistries()} with the UI card names
 * (CEIDG is shown on the "KRS / CEIDG" card) and never count as negative evidence.
 */
public final class RegistryMerge {

    private RegistryMerge() {
    }

    public static RegistryRecord merge(String nip, List<RegistryApi.Result> results) {
        Map<String, RegistryApi.Result> by = results.stream()
                .collect(Collectors.toMap(RegistryApi.Result::registry, Function.identity(), (a, b) -> b));
        RegistryApi.Result wl = by.get("VAT_WHITELIST");
        RegistryApi.Result rg = by.get("REGON");
        RegistryApi.Result kc = by.containsKey("CEIDG") ? by.get("CEIDG") : by.get("KRS");
        RegistryApi.Result vi = by.get("VIES");

        Set<String> unavailable = new LinkedHashSet<>();
        if (wl == null || wl.unavailable()) {
            unavailable.add("VAT_WHITELIST");
        }
        if (rg == null || rg.unavailable()) {
            unavailable.add("REGON");
        }
        if (kc == null || kc.unavailable()) {
            unavailable.add("KRS");
        }
        if (vi == null || vi.unavailable()) {
            unavailable.add("VIES");
        }
        RegistryApi.Record w = rec(wl);
        RegistryApi.Record r = rec(rg);
        RegistryApi.Record k = rec(kc);
        RegistryApi.Record v = rec(vi);

        boolean found = !(rg != null && rg.notFound()) && !(kc != null && kc.notFound());
        boolean active = (r == null || !Boolean.FALSE.equals(r.active())) && (k == null || !Boolean.FALSE.equals(k.active()));
        RegistryApi.Address address = first(r == null ? null : r.address(), k == null ? null : k.address(),
                w == null ? null : w.address());
        String statusVat = w != null ? w.statusVat() : wl != null && wl.notFound() ? "Niezarejestrowany" : null;
        Set<String> ibans = w == null || w.ibans() == null ? Set.of()
                : w.ibans().stream().map(RegistryRecord::normalizeIban).collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> reps = k == null || k.representatives() == null ? List.of()
                : k.representatives().stream().map(RegistryApi.Representative::fullName).filter(s -> !s.isBlank()).toList();
        Set<String> flags = k == null || k.flags() == null ? Set.of() : new LinkedHashSet<>(k.flags());
        boolean viesValid = v != null ? !Boolean.FALSE.equals(v.vatEuValid()) : vi == null || !vi.notFound();
        return new RegistryRecord(nip, found, active,
                first(r == null ? null : r.legalName(), k == null ? null : k.legalName(), w == null ? null : w.legalName()),
                first(k == null ? null : k.legalForm(), r == null ? null : r.legalForm()),
                address == null ? null : address.street(), address == null ? null : address.postalCode(),
                address == null ? null : address.city(),
                first(r == null ? null : r.regon(), w == null ? null : w.regon(), k == null ? null : k.regon()),
                first(r == null ? null : r.krs(), w == null ? null : w.krs(), k == null ? null : k.krs()),
                r == null ? null : r.pkd(),
                first(r == null ? null : r.startDate(), k == null ? null : k.startDate()),
                statusVat, Set.copyOf(ibans), reps, Set.copyOf(flags), viesValid, Set.copyOf(unavailable));
    }

    private static RegistryApi.Record rec(RegistryApi.Result r) {
        return r != null && r.found() ? r.record() : null;
    }

    @SafeVarargs
    private static <T> T first(T... values) {
        for (T t : values) {
            if (t != null && !(t instanceof String s && s.isBlank())) {
                return t;
            }
        }
        return null;
    }

    /** Mode of a check as the officer should see it. */
    public static String mode(RegistryApi.CheckCompleted c) {
        return Optional.ofNullable(c.mode()).orElse("MOCK");
    }
}
