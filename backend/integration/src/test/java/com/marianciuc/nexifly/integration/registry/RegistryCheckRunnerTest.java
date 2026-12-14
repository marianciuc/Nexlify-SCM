package com.marianciuc.nexifly.integration.registry;

import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.AGROPOL;
import static com.marianciuc.nexifly.integration.registry.RegistryFixtures.AGROPOL_IBAN;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.integration.registry.adapter.MockRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** T-INT-10: cache hit does not call the adapter; refresh bypasses it; UNAVAILABLE is not cached. */
class RegistryCheckRunnerTest {

    private final ExecutorService executor = RegistryFixtures.virtualThreads();
    private final AtomicInteger calls = new AtomicInteger();
    private final RegistryTransport counting = new RegistryTransport() {
        final MockRegistryTransport delegate = new MockRegistryTransport(RegistryFixtures.JSON, RegistryFixtures.CLOCK, null);

        @Override
        public Reply get(RegistryName registry, String pathAndQuery) {
            calls.incrementAndGet();
            return delegate.get(registry, pathAndQuery);
        }
    };

    @AfterEach
    void close() {
        executor.shutdownNow();
    }

    @Test
    void secondCheckIsServedFromTheCacheAndRefreshCallsAgain() {
        RegistryFixtures.MapCache cache = new RegistryFixtures.MapCache();
        RegistryCheckRunner runner = RegistryFixtures.runner(RegistryFixtures.transports("MOCK", counting, null), cache, executor);

        List<RegistryResult> first = runner.check(AGROPOL, AGROPOL_IBAN, false);
        int afterFirst = calls.get();
        List<RegistryResult> second = runner.check(AGROPOL, AGROPOL_IBAN, false);

        assertThat(afterFirst).isEqualTo(4);
        assertThat(calls.get()).isEqualTo(afterFirst);
        assertThat(first).noneMatch(RegistryResult::cached);
        assertThat(second).allMatch(RegistryResult::cached);
        assertThat(second).extracting(RegistryResult::record).isEqualTo(first.stream().map(RegistryResult::record).toList());

        runner.check(AGROPOL, AGROPOL_IBAN, true);
        assertThat(calls.get()).isEqualTo(afterFirst * 2);
    }

    @Test
    void unavailableAnswersAreNotCached() {
        RegistryFixtures.MapCache cache = new RegistryFixtures.MapCache();
        RegistryCheckRunner runner = RegistryFixtures.runner(RegistryFixtures.transports("MOCK", counting, null), cache, executor);

        runner.check("1234567899", null, false);

        assertThat(cache.entries.keySet()).noneMatch(k -> k.startsWith("VAT_WHITELIST"));
        assertThat(cache.entries.keySet()).anyMatch(k -> k.startsWith("REGON"));
    }

    @Test
    void liveModeKeepsKeyedRegistriesOnTheMockAndMarksTheMode() {
        RegistryTransport live = (registry, path) -> new RegistryTransport.Reply(503, "");
        RegistryCheckRunner runner = RegistryFixtures.runner(RegistryFixtures.transports("LIVE", counting, live),
                new RegistryFixtures.MapCache(), executor);

        List<RegistryResult> results = runner.check(AGROPOL, AGROPOL_IBAN, false);

        assertThat(RegistryFixtures.result(results, RegistryName.REGON).mode()).isEqualTo("MOCK");
        assertThat(RegistryFixtures.result(results, RegistryName.REGON).status()).isEqualTo(RegistryResult.Status.FOUND);
        RegistryResult wl = RegistryFixtures.result(results, RegistryName.VAT_WHITELIST);
        assertThat(wl.mode()).isEqualTo("LIVE");
        assertThat(wl.status()).isEqualTo(RegistryResult.Status.UNAVAILABLE);
        assertThat(RegistryCheckService.mode(results)).isEqualTo("LIVE");
    }
}
