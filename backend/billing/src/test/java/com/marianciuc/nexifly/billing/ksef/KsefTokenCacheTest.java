package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
import com.marianciuc.nexifly.billing.ksef.KsefGateway.InvoiceStatus;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.OnlineSession;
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
    void transientRefreshFailureKeepsAStillValidToken() {
        AtomicInteger refreshes = new AtomicInteger();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("gateway", new RefreshOnly(() -> {
            refreshes.incrementAndGet();
            throw new KsefTransientException("KSEF_NETWORK", null);
        }));
        KsefTokenCache withGateway = new KsefTokenCache(beans.getBeanProvider(KsefGateway.class), clock);

        AccessToken nearExpiry = withGateway.token(company, login(Duration.ofSeconds(30)));
        assertThat(withGateway.token(company, login(Duration.ofSeconds(30)))).isSameAs(nearExpiry);
        assertThat(refreshes).hasValue(1);
        assertThat(logins).hasValue(1);

        UUID other = UUID.randomUUID();
        withGateway.token(other, login(Duration.ofSeconds(-5))); // already expired: nothing to fall back on
        assertThatThrownBy(() -> withGateway.token(other, login(Duration.ofSeconds(-5))))
                .isInstanceOf(KsefTransientException.class);
    }

    @Test
    void evictNeverWaitsForASignInAndDropsItsResult() throws Exception {
        AtomicInteger evictions = new AtomicInteger();
        AccessToken during = cache.token(company, () -> {
            Thread evictor = new Thread(() -> {
                cache.evict(company);
                evictions.incrementAndGet();
            });
            evictor.start();
            try {
                evictor.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return login(Duration.ofMinutes(15)).get();
        });
        assertThat(evictions).hasValue(1); // did not block on the sign-in in progress
        AccessToken next = cache.token(company, login(Duration.ofMinutes(15)));
        assertThat(next).isNotEqualTo(during); // the sign-in that raced the eviction was not kept
        assertThat(logins).hasValue(2);
    }

    @Test
    void evictionBetweenSignInAndCachingIsNotLost() throws Exception {
        CountDownLatch signedIn = new CountDownLatch(1);
        CountDownLatch evicted = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<AccessToken> old = pool.submit(() -> cache.token(company, () -> {
                AccessToken withOldCredentials = login(Duration.ofMinutes(15)).get();
                signedIn.countDown();
                try {
                    evicted.await(5, TimeUnit.SECONDS); // the credentials change lands now
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return withOldCredentials;
            }));
            assertThat(signedIn.await(5, TimeUnit.SECONDS)).isTrue();
            cache.evict(company);
            evicted.countDown();
            AccessToken stale = old.get(5, TimeUnit.SECONDS);

            AccessToken next = cache.token(company, login(Duration.ofMinutes(15)));
            assertThat(next).isNotEqualTo(stale);
            assertThat(logins).hasValue(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void noTokenFromBeforeAnEvictionIsServedAfterIt() throws Exception {
        java.util.concurrent.atomic.AtomicInteger credentials = new java.util.concurrent.atomic.AtomicInteger();
        // the token names the credentials version its sign-in started with
        Supplier<AccessToken> signIn = () -> new AccessToken("v" + credentials.get() + "-" + logins.incrementAndGet(),
                NOW.plus(Duration.ofMinutes(15)), "refresh");
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> callers = new java.util.ArrayList<>();
            for (int t = 0; t < 2; t++) {
                callers.add(pool.submit(() -> {
                    while (!stop.get()) {
                        cache.token(company, signIn);
                    }
                }));
            }
            for (int i = 0; i < 2_000; i++) {
                int version = credentials.incrementAndGet();
                cache.evict(company);
                String served = cache.token(company, signIn).token();
                int seen = Integer.parseInt(served.substring(1, served.indexOf('-')));
                assertThat(seen).as("token %s served after eviction %d", served, version)
                        .isGreaterThanOrEqualTo(version);
            }
            stop.set(true);
            for (Future<?> f : callers) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            stop.set(true);
            pool.shutdownNow();
        }
    }

    /** A gateway that only refreshes, as the cache uses it. */
    private record RefreshOnly(Supplier<AccessToken> refresh) implements KsefGateway {
        public AccessToken authenticate(KsefSettingsService.KsefCredentials c) {
            throw new UnsupportedOperationException();
        }

        public AccessToken refresh(AccessToken t) {
            return refresh.get();
        }

        public OnlineSession openSession(AccessToken t) {
            throw new UnsupportedOperationException();
        }

        public String sendInvoice(AccessToken t, OnlineSession s, byte[] xml) {
            throw new UnsupportedOperationException();
        }

        public void closeSession(AccessToken t, String ref) {
            throw new UnsupportedOperationException();
        }

        public InvoiceStatus status(AccessToken t, String s, String i) {
            throw new UnsupportedOperationException();
        }

        public java.util.Optional<byte[]> upo(AccessToken t, String s, String n) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void loginReturningNothingIsAnError() {
        assertThatThrownBy(() -> cache.token(company, () -> null)).isInstanceOf(IllegalStateException.class);
    }
}
