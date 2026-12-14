package com.marianciuc.nexifly.users;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

import com.marianciuc.nexifly.users.kyb.KybMonitoring;
import com.marianciuc.nexifly.users.kyb.KybService;
import com.marianciuc.nexifly.users.kyb.RegistryRecord;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Address;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Record;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Representative;
import com.marianciuc.nexifly.users.kyb.registry.RegistryApi.Result;
import com.marianciuc.nexifly.users.kyb.registry.RegistryGateway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * integration's registry ACL replaced for users tests: answers like integration's MOCK stubs
 * ({@code integration/src/main/resources/registry-mocks}) for the demo NIPs and delivers the
 * {@code RegistryCheckCompleted} payload synchronously, as the event consumer would. Tests can alter the answer of
 * a NIP ({@link FakeRegistry#override}) - the "mutable fixtures" of the monitoring scenario.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestRegistry {

    @Bean
    @Primary
    FakeRegistry fakeRegistry(Clock clock, ObjectProvider<KybService> kyb, ObjectProvider<KybMonitoring> monitoring,
                              PlatformTransactionManager txManager) {
        return new FakeRegistry(clock, kyb, monitoring, txManager);
    }

    public static class FakeRegistry implements RegistryGateway {

        public final List<RegistryApi.CheckRequest> requests = new CopyOnWriteArrayList<>();
        public final Map<String, UnaryOperator<List<Result>>> overrides = new ConcurrentHashMap<>();
        private final Map<UUID, UUID> checkIds = new ConcurrentHashMap<>();
        private final Clock clock;
        private final ObjectProvider<KybService> kyb;
        private final ObjectProvider<KybMonitoring> monitoring;
        private final TransactionTemplate tx;

        FakeRegistry(Clock clock, ObjectProvider<KybService> kyb, ObjectProvider<KybMonitoring> monitoring,
                     PlatformTransactionManager txManager) {
            this.clock = clock;
            this.kyb = kyb;
            this.monitoring = monitoring;
            this.tx = new TransactionTemplate(txManager);
            this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        }

        public void override(String nip, UnaryOperator<List<Result>> change) {
            overrides.put(nip, change);
        }

        @Override
        public UUID requestChecks(RegistryApi.CheckRequest request) {
            requests.add(request);
            UUID checkId = checkIds.computeIfAbsent(request.caseId(), k -> UUID.randomUUID());
            RegistryApi.CheckCompleted done = completed(checkId, request);
            tx.executeWithoutResult(s -> {
                if ("MONITORING".equals(request.purpose())) {
                    monitoring.getObject().applyMonitoringResults(done);
                } else {
                    kyb.getObject().applyRegistryResults(done);
                }
            });
            return checkId;
        }

        public RegistryApi.CheckCompleted completed(UUID checkId, RegistryApi.CheckRequest request) {
            List<Result> results = results(request.nip(), request.iban());
            boolean partial = results.stream().anyMatch(Result::unavailable);
            return new RegistryApi.CheckCompleted(checkId, request.caseId(), request.companyId(), request.purpose(), "MOCK",
                    partial ? "PARTIAL" : "COMPLETED", clock.instant(), results);
        }

        @Override
        public RegistryApi.Lookup lookup(String nip, String iban) {
            return new RegistryApi.Lookup("MOCK", results(nip, iban).subList(0, 2));
        }

        public List<Result> results(String nip, String iban) {
            List<Result> base = base(nip, iban);
            UnaryOperator<List<Result>> o = overrides.get(nip);
            return o == null ? base : o.apply(new ArrayList<>(base));
        }

        private List<Result> base(String nip, String iban) {
            LocalDate today = LocalDate.now(clock);
            Instant now = clock.instant();
            Fixture f = FIXTURES.get(nip);
            if (f == null) {
                boolean assigned = iban != null && !iban.isBlank() && !nip.endsWith("13")
                        && !RegistryRecord.normalizeIban(iban).endsWith("0000");
                f = new Fixture(nip, "Firma " + nip + " sp. z o.o.", "sp. z o.o.", "ul. Testowa 1", "00-950", "Warszawa",
                        "00009" + nip.substring(5), "14" + nip.substring(0, 7), today.minusYears(3),
                        assigned ? RegistryRecord.normalizeIban(iban) : null, List.of(), List.of());
            } else {
                f = f.at(today);
            }
            String normalized = iban == null ? null : RegistryRecord.normalizeIban(iban);
            Address a = new Address(f.street, f.zip, f.city);
            List<String> ibans = f.iban == null ? List.of() : List.of(f.iban);
            Record wl = new Record(true, true, f.name.toUpperCase(), null, a, f.regon, f.krs, null, f.start, null, "Czynny",
                    ibans, normalized == null ? null : ibans.contains(normalized), null, null, null, null);
            Record rg = new Record(true, true, f.name, f.form, a, f.regon, f.krs, "46.90.Z", f.start, null, null, null, null,
                    null, null, null, "P");
            Record krs = new Record(true, true, f.name.toUpperCase(), f.form, a, f.regon, f.krs, null, f.start, null, null,
                    null, null, f.reps, f.flags, null, null);
            Record vies = new Record(true, null, f.name.toUpperCase(), null, null, null, null, null, null, null, null, null,
                    null, null, null, !nip.endsWith("77"), null);
            return List.of(new Result("VAT_WHITELIST", "FOUND", "MOCK", now, false, wl, null),
                    new Result("REGON", "FOUND", "MOCK", now, false, rg, null),
                    new Result("KRS", "FOUND", "MOCK", now, false, krs, null),
                    new Result("VIES", "FOUND", "MOCK", now, false, vies, null));
        }
    }

    record Fixture(String nip, String name, String form, String street, String zip, String city, String krs, String regon,
                   LocalDate start, String iban, List<Representative> reps, List<String> flags) {
        /** {@code start} of the static table is an offset from 2000-01-01, re-based on "today". */
        Fixture at(LocalDate today) {
            LocalDate base = LocalDate.of(2000, 1, 1);
            LocalDate s = today.minusYears(base.getYear() - start.getYear()).minusMonths(start.getMonthValue() - 1);
            return new Fixture(nip, name, form, street, zip, city, krs, regon, s, iban, reps, flags);
        }
    }

    private static Fixture fx(String nip, String name, String form, String street, String zip, String city, String krs,
                              int yearsAgo, int monthsAgo, String iban, List<String> reps, String regon, List<String> flags) {
        return new Fixture(nip, name, form, street, zip, city, krs, regon == null ? "32" + nip.substring(0, 7) : regon,
                LocalDate.of(2000 - yearsAgo, 1 + monthsAgo, 1), iban,
                reps.stream().map(n -> new Representative(n.split(" ")[0], n.split(" ")[1], null)).toList(), flags);
    }

    /** = integration registry-mocks (canonical demo identity, backend/README.md). */
    static final Map<String, Fixture> FIXTURES = Map.of(
            "5252812355", fx("5252812355", "Nexlify Platform sp. z o.o.", "sp. z o.o.", "ul. Wały Chrobrego 1", "70-500",
                    "Szczecin", "0000812345", 4, 0, "PL61109010140000071219812874", List.of("Vladimir Marianciuc"), null, List.of()),
            "5833012343", fx("5833012343", "Hurtownia Bałtyk sp. z o.o.", "sp. z o.o.", "ul. Długie Pobrzeże 12", "80-888",
                    "Gdańsk", "0000234567", 9, 0, "PL27114020040000300201355387",
                    List.of("Marek Bałtycki", "Joanna Wiśniewska"), null, List.of()),
            "7122903451", fx("7122903451", "Agro-Pol S.A.", "S.A.", "ul. Rolnicza 7", "70-001", "Szczecin", "0000345678", 12, 0,
                    "PL84101010230000261395123456", List.of("Piotr Rolny", "Anna Zielińska"), null, List.of()),
            "7781405674", fx("7781405674", "Mega-Trade sp. z o.o.", "sp. z o.o.", "ul. Głogowska 210", "60-104", "Poznań",
                    "0000456789", 6, 0, "PL10105000997603123456789123", List.of("Tomasz Megowski"), null, List.of()),
            "9591183208", fx("9591183208", "Hurtownia Bracia Nowak sp. j.", "sp. j.", "ul. Przemysłowa 14", "26-600", "Radom",
                    "0000567890", 7, 0, "PL34109010140000071219812875", List.of("Jan Nowak", "Adam Nowak"), null, List.of()),
            "5830000026", fx("5830000026", "Pomorze Bud sp. z o.o.", "sp. z o.o.", "ul. Portowa 3", "81-350", "Gdynia",
                    "0000678901", 0, 8, "PL20102055581111123456789012", List.of("Karol Pomorski"), null, List.of()),
            "2040000036", fx("2040000036", "Likwidator Trade sp. z o.o.", "sp. z o.o.", "ul. Smutna 1", "00-001", "Warszawa",
                    "0000789012", 3, 0, "PL48105000997603123456780000", List.of("Zenon Kowal"), "146000000",
                    List.of("LIQUIDATION")));
}
