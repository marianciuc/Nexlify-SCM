package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class KsefTokenCacheTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final KsefTokenCache cache = new KsefTokenCache(new StaticListableBeanFactory()
            .getBeanProvider(KsefGateway.class), clock);
    private final UUID company = UUID.randomUUID();
    private final AtomicInteger logins = new AtomicInteger();

    private Supplier<AccessToken> login(Duration lifetime) {
        return () -> new AccessToken("access-" + logins.incrementAndGet(), NOW.plus(lifetime), "refresh");
    }

    @Test
    void concurrentCallersLogInOnce() throws Exception {
        CountDownLatch inLogin = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Supplier<AccessToken> slow = () -> {
            inLogin.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return login(Duration.ofMinutes(15)).get();
        };
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<AccessToken> first = pool.submit(() -> cache.token(company, slow));
            inLogin.await(5, TimeUnit.SECONDS);
            Future<AccessToken> second = pool.submit(() -> cache.token(company, slow));
            Future<AccessToken> third = pool.submit(() -> cache.token(company, slow));
            Thread.sleep(50);
            release.countDown();
            assertThat(second.get(5, TimeUnit.SECONDS)).isSameAs(first.get(5, TimeUnit.SECONDS));
            assertThat(third.get(5, TimeUnit.SECONDS)).isSameAs(first.get());
        } finally {
            pool.shutdownNow();
        }
        assertThat(logins).hasValue(1);
        // another company has its own entry
        cache.token(UUID.randomUUID(), login(Duration.ofMinutes(15)));
        assertThat(logins).hasValue(2);
    }

    @Test
    void evictForcesTheNextCallToLogIn() {
        AccessToken first = cache.token(company, login(Duration.ofMinutes(15)));
        cache.evict(company);
        AccessToken second = cache.token(company, login(Duration.ofMinutes(15)));

        assertThat(second).isNotEqualTo(first);
        assertThat(logins).hasValue(2);
    }

    @Test
    void expiringTokenWithoutAGatewayLogsInAgain() {
        cache.token(company, login(Duration.ofSeconds(30))); // already inside the refresh margin
        cache.token(company, login(Duration.ofSeconds(30)));
        assertThat(logins).hasValue(2);
    }

    @Test
    void unauthorizedDropsTheEntryAndRetriesOnce() {
        AtomicInteger calls = new AtomicInteger();
        String result = cache.withToken(company, login(Duration.ofMinutes(15)), t -> {
            if (calls.incrementAndGet() == 1) {
                throw new KsefRejectedException("KSEF_UNAUTHORIZED", 401, "expired");
            }
            return t.token();
        });

        assertThat(result).isEqualTo("access-2");
        assertThat(logins).hasValue(2);

        // twice unauthorized: the second failure surfaces and nothing stale stays cached
        assertThatThrownBy(() -> cache.withToken(company, login(Duration.ofMinutes(15)), t -> {
            throw new KsefRejectedException("KSEF_UNAUTHORIZED", 401, "expired");
        })).isInstanceOf(KsefRejectedException.class);
        cache.token(company, login(Duration.ofMinutes(15)));
        assertThat(logins).hasValue(4);

        // other failures do not drop the token
        assertThatThrownBy(() -> cache.withToken(company, login(Duration.ofMinutes(15)), t -> {
            throw new KsefRejectedException("KSEF_HTTP_400", 400, "bad");
        })).isInstanceOf(KsefRejectedException.class);
        assertThatThrownBy(() -> cache.withToken(company, login(Duration.ofMinutes(15)), t -> {
            throw new KsefTransientException("KSEF_NETWORK", null);
        })).isInstanceOf(KsefTransientException.class);
        cache.token(company, login(Duration.ofMinutes(15)));
        assertThat(logins).hasValue(4);
    }

    @Test
    void invalidateDropsOnlyTheStaleToken() {
        AccessToken first = cache.token(company, login(Duration.ofMinutes(15)));
        cache.evict(company);
        AccessToken second = cache.token(company, login(Duration.ofMinutes(15)));

        cache.invalidate(company, first); // someone still holding the old one reports 401
        assertThat(cache.token(company, login(Duration.ofMinutes(15)))).isSameAs(second);
        cache.invalidate(company, second);
        assertThat(cache.token(company, login(Duration.ofMinutes(15)))).isNotSameAs(second);
    }

    @Test
    void loginReturningNothingIsAnError() {
        assertThatThrownBy(() -> cache.token(company, () -> null)).isInstanceOf(IllegalStateException.class);
    }
}
