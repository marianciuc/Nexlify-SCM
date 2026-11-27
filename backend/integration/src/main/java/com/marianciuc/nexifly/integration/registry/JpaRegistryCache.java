package com.marianciuc.nexifly.integration.registry;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** {@link RegistryCache} on {@code registry_cache}. Cache failures never fail a check (they only cost a call). */
public class JpaRegistryCache implements RegistryCache {

    private static final Logger log = LoggerFactory.getLogger(JpaRegistryCache.class);

    private final RegistryCacheRepository repo;
    private final JsonMapper json;
    private final Clock clock;
    private final Duration ttl;

    public JpaRegistryCache(RegistryCacheRepository repo, JsonMapper json, Clock clock, Duration ttl) {
        this.repo = repo;
        this.json = json;
        this.clock = clock;
        this.ttl = ttl;
    }

    @Override
    public Optional<RegistryResult> get(RegistryName registry, String key) {
        try {
            return repo.findById(new RegistryCacheEn.Key(registry.name(), key))
                    .filter(e -> e.getFetchedAt().isAfter(clock.instant().minus(ttl)))
                    .map(e -> new RegistryResult(registry, RegistryResult.Status.valueOf(e.getStatus()), e.getMode(),
                            e.getFetchedAt(), true,
                            e.getRecord() == null ? null : json.readValue(e.getRecord(), RegistryRecord.class), null));
        } catch (RuntimeException e) {
            log.warn("Registry cache read {}:{} failed: {}", registry, key, e.toString());
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, RegistryResult result) {
        if (result.status() == RegistryResult.Status.UNAVAILABLE) {
            return;
        }
        try {
            RegistryCacheEn e = new RegistryCacheEn();
            e.setRegistry(result.registry().name());
            e.setCacheKey(key);
            e.setStatus(result.status().name());
            e.setMode(result.mode());
            e.setRecord(result.record() == null ? null : json.writeValueAsString(result.record()));
            e.setFetchedAt(result.fetchedAt());
            repo.save(e);
        } catch (RuntimeException ex) {
            log.warn("Registry cache write {}:{} failed: {}", result.registry(), key, ex.toString());
        }
    }
}
