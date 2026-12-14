package com.marianciuc.nexifly.inventory.common;

import java.util.UUID;

import com.marianciuc.nexifly.commons.error.NotFoundException;

/** Parses path ids; a malformed id is reported as 404 (the resource cannot exist). */
public final class Ids {

    private Ids() {
    }

    public static UUID uuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new NotFoundException("Resource not found");
        }
    }

    public static UUID uuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
