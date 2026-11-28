package com.marianciuc.nexifly.integration.registry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.registry.adapter.MockRegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryAdapters;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransport;
import com.marianciuc.nexifly.integration.registry.adapter.RegistryTransports;
import tools.jackson.databind.json.JsonMapper;

/** Shared test wiring: MOCK transport on the shipped stubs, in-memory cache, fixed clock. */
final class RegistryFixtures {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-26T10:00:00Z"), ZoneId.of("Europe/Warsaw"));
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String AGROPOL = "7122903451";
    static final String AGROPOL_IBAN = "PL84101010230000261395123456";
    static final String POMORZE = "5830000026";
    static final String LIKWIDATOR = "2040000036";

    private RegistryFixtures() {
    }

    static IntegrationProperties.Registries cfg(String mode) {
        return new IntegrationProperties.Registries(mode, null, Duration.ofMillis(300), null, null, null, null, null);
    }

    static RegistryTransports mockTransports(String overrideDir) {
        return new RegistryTransports(cfg("MOCK"), new MockRegistryTransport(JSON, CLOCK, overrideDir), null);
    }

    static RegistryTransports transports(String mode, RegistryTransport mock, RegistryTransport live) {
        return new RegistryTransports(cfg(mode), mock, live);
    }

    static RegistryCheckRunner runner(RegistryTransports t, RegistryCache cache, ExecutorService executor) {
        return new RegistryCheckRunner(new RegistryAdapters.WhiteListAdapter(t, JSON, CLOCK),
                new RegistryAdapters.RegonAdapter(t, JSON, CLOCK), new RegistryAdapters.KrsAdapter(t, JSON, CLOCK),
                new RegistryAdapters.CeidgAdapter(t, JSON, CLOCK), new RegistryAdapters.ViesAdapter(t, JSON, CLOCK),
                t, cache, executor, Duration.ofMillis(300), CLOCK);
    }

    static ExecutorService virtualThreads() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    static RegistryResult result(List<RegistryResult> results, RegistryName registry) {
        return results.stream().filter(r -> r.registry() == registry).findFirst()
                .orElseThrow(() -> new AssertionError("no " + registry + " in " + results));
    }

    /** In-memory {@link RegistryCache}. */
    static final class MapCache implements RegistryCache {
        final Map<String, RegistryResult> entries = new ConcurrentHashMap<>();

        @Override
        public Optional<RegistryResult> get(RegistryName registry, String key) {
            return Optional.ofNullable(entries.get(registry + ":" + key));
        }

        @Override
        public void put(String key, RegistryResult result) {
            if (result.status() != RegistryResult.Status.UNAVAILABLE) {
                entries.put(result.registry() + ":" + key, result);
            }
        }
    }
}
