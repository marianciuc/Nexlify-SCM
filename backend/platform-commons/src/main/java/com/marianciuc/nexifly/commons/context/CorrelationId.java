package com.marianciuc.nexifly.commons.context;

import java.util.Optional;
import java.util.UUID;

import org.slf4j.MDC;

/** Correlation id of the current unit of work (HTTP request or consumed message), kept in the MDC. */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private CorrelationId() {
    }

    public static Optional<UUID> current() {
        return parse(MDC.get(MDC_KEY));
    }

    /** Current id, or a fresh one when nothing is bound (e.g. a scheduled job). */
    public static UUID currentOrNew() {
        return current().orElseGet(UUID::randomUUID);
    }

    public static Optional<UUID> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(raw.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
