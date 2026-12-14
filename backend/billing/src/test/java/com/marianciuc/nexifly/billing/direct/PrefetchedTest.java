package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class PrefetchedTest {

    @Test
    void askedValueIsReturnedAndNotAskedAgain() {
        AtomicInteger calls = new AtomicInteger();
        Prefetched<String> p = Prefetched.ask(() -> "v" + calls.incrementAndGet());
        assertThat(p.get()).isEqualTo("v1");
        assertThat(p.get()).isEqualTo("v1");
        assertThat(calls).hasValue(1);
    }

    @Test
    void failureIsKeptAndThrownWhereTheValueIsNeeded() {
        Prefetched<String> p = Prefetched.ask(() -> {
            throw new IllegalArgumentException("down");
        });
        assertThatThrownBy(p::get).isInstanceOf(IllegalArgumentException.class).hasMessage("down");
    }

    @Test
    void notAskedValueFailsFastInsteadOfCallingUnderTheLock() {
        Prefetched<String> p = Prefetched.notAsked();
        assertThatThrownBy(p::get).isInstanceOf(IllegalStateException.class).hasMessageContaining("not asked");
    }
}
