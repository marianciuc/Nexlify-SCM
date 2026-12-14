package com.marianciuc.nexifly.commons.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Behaviour every {@link IdempotencyStore} must have; run against Postgres and Redis. */
final class IdempotencyStoreContract {

    private IdempotencyStoreContract() {
    }

    static void verify(IdempotencyStore store) {
        IdempotencyScope scope = new IdempotencyScope(UUID.randomUUID().toString(), "POST", "/orders",
                UUID.randomUUID().toString());
        IdempotencyScope otherUser = new IdempotencyScope(UUID.randomUUID().toString(), "POST", "/orders",
                scope.key());

        assertThat(store.reserve(scope, "h1", Duration.ofMinutes(1))).isEmpty();
        Optional<IdempotencyRecord> inFlight = store.reserve(scope, "h1", Duration.ofMinutes(1));
        assertThat(inFlight).hasValueSatisfying(r -> {
            assertThat(r.inProgress()).isTrue();
            assertThat(r.requestHash()).isEqualTo("h1");
        });
        assertThat(store.reserve(otherUser, "h2", Duration.ofMinutes(1))).isEmpty();

        byte[] body = "{\"id\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        store.complete(scope, "h1", new StoredResponse(201, "application/json", "/orders/x", body),
                Duration.ofHours(24));
        IdempotencyRecord done = store.reserve(scope, "h1", Duration.ofMinutes(1)).orElseThrow();
        assertThat(done.inProgress()).isFalse();
        assertThat(done.response().status()).isEqualTo(201);
        assertThat(done.response().contentType()).isEqualTo("application/json");
        assertThat(done.response().location()).isEqualTo("/orders/x");
        assertThat(done.response().body()).isEqualTo(body);

        store.release(scope);
        assertThat(store.reserve(scope, "h3", Duration.ofMinutes(1))).isEmpty();
    }
}
