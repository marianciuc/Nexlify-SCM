package com.marianciuc.nexifly.integration.importing;

import java.time.Duration;

/** Backoff wait between row retries; replaced in tests. */
@FunctionalInterface
public interface Sleeper {

    void sleep(Duration duration);

    Sleeper REAL = d -> {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };
}
