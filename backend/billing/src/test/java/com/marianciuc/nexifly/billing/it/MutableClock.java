package com.marianciuc.nexifly.billing.it;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import com.marianciuc.nexifly.commons.time.NexlifyTime;

/** A clock the test moves by hand (starts at the real now, Europe/Warsaw); time never passes on its own. */
final class MutableClock extends Clock {

    private final AtomicReference<Instant> now;

    MutableClock() {
        this(new AtomicReference<>(Instant.now()));
    }

    private MutableClock(AtomicReference<Instant> now) {
        this.now = now;
    }

    void advance(Duration d) {
        now.updateAndGet(t -> t.plus(d));
    }

    /** Moves the clock to {@code at}. */
    void set(Instant at) {
        now.set(at);
    }

    @Override
    public ZoneId getZone() {
        return NexlifyTime.ZONE;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return zone.equals(NexlifyTime.ZONE) ? this : Clock.fixed(now.get(), zone);
    }

    @Override
    public Instant instant() {
        return now.get();
    }
}
