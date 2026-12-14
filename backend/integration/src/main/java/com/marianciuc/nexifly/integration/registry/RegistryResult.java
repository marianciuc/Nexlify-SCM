package com.marianciuc.nexifly.integration.registry;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Answer of one registry inside a check (event {@code RegistryCheckCompleted.results[]}, note 37 §8).
 *
 * @param mode   MOCK | LIVE - the officer must see that a check was demonstrational (note 24 §5.5)
 * @param cached served from {@code registry_cache} (24 h) without calling the adapter
 * @param error  short reason when UNAVAILABLE (timeout, HTTP 5xx, not configured)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RegistryResult(RegistryName registry, Status status, String mode, Instant fetchedAt, boolean cached,
                             RegistryRecord record, String error) {

    public enum Status { FOUND, NOT_FOUND, UNAVAILABLE }

    public static RegistryResult found(RegistryName registry, String mode, Instant at, RegistryRecord record) {
        return new RegistryResult(registry, Status.FOUND, mode, at, false, record, null);
    }

    public static RegistryResult notFound(RegistryName registry, String mode, Instant at) {
        return new RegistryResult(registry, Status.NOT_FOUND, mode, at, false, null, null);
    }

    public static RegistryResult unavailable(RegistryName registry, String mode, Instant at, String error) {
        return new RegistryResult(registry, Status.UNAVAILABLE, mode, at, false, null, error);
    }

    public RegistryResult asCached() {
        return new RegistryResult(registry, status, mode, fetchedAt, true, record, error);
    }
}
