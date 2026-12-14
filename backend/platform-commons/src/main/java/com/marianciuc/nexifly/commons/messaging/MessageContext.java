package com.marianciuc.nexifly.commons.messaging;

import java.util.Optional;
import java.util.UUID;

/**
 * Thread-bound id of the message being consumed. {@link IdempotentConsumer} binds it while the handler runs so
 * that events written to the outbox by the handler get it as {@code causationId}.
 */
public final class MessageContext {

    private static final ThreadLocal<UUID> CAUSATION = new ThreadLocal<>();

    private MessageContext() {
    }

    public static Optional<UUID> causationId() {
        return Optional.ofNullable(CAUSATION.get());
    }

    static UUID bind(UUID eventId) {
        UUID previous = CAUSATION.get();
        CAUSATION.set(eventId);
        return previous;
    }

    static void restore(UUID previous) {
        if (previous == null) {
            CAUSATION.remove();
        } else {
            CAUSATION.set(previous);
        }
    }
}
