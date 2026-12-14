package com.marianciuc.nexifly.integration.registry;

import java.util.Optional;

/** 24 h cache of FOUND / NOT_FOUND registry answers (note 24 §5.5); UNAVAILABLE is never stored. */
public interface RegistryCache {

    Optional<RegistryResult> get(RegistryName registry, String key);

    void put(String key, RegistryResult result);
}
