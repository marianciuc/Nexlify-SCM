package com.marianciuc.nexifly.users.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.marianciuc.nexifly.users.TestContainers;
import com.marianciuc.nexifly.users.TestKeycloak;
import com.marianciuc.nexifly.users.TestRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Security fix of the WS-0 refresh restore, against real Redis: a revocation that runs while a refresh is in flight
 * (between {@code takeRefresh} and {@code restoreRefresh}) always wins, the in-flight access token is reachable by
 * the revoke paths, the restore never extends the token's life and the restored token stays single-use.
 */
@SpringBootTest
@ActiveProfiles("local")
@Import({TestContainers.class, TestKeycloak.class, TestRegistry.class})
@Tag("integration")
class SessionStoreRevocationIT {

    @Autowired
    SessionStore sessions;
    @Autowired
    StringRedisTemplate redis;

    private SessionStore.Issued login(UUID userId, String keycloakSid) {
        SessionData identity = new SessionData(null, userId, "jan@firma.pl", "Jan", "Kowalski", null, null,
                List.of("COMPANY_ADMIN"), List.of(), List.of(), "development", "jwt", "Chrome", null, keycloakSid);
        return sessions.issue(identity, null, Instant.now(), "kc-refresh-0", Duration.ofMinutes(5));
    }

    private static SessionStore.RefreshData withKeycloak(SessionStore.Taken t, String keycloakRefresh) {
        SessionStore.RefreshData rd = t.data();
        return new SessionStore.RefreshData(rd.sessionId(), rd.userId(), rd.accessToken(), rd.device(), rd.createdAt(),
                keycloakRefresh, rd.keycloakSessionId());
    }

    @Test
    void transientFailure_restore_keepsSession_singleUse_andTtlNotExtended() {
        UUID user = UUID.randomUUID();
        SessionStore.Issued s = login(user, "sid-1");
        long before = redis.getExpire(SessionStore.REFRESH_KEY + s.refreshToken());

        SessionStore.Taken t = sessions.takeRefresh(s.refreshToken()).orElseThrow();
        assertThat(sessions.takeRefresh(s.refreshToken())).isEmpty(); // taken: a concurrent second use gets nothing
        assertThat(sessions.restoreRefresh(t, withKeycloak(t, "kc-refresh-1"))).isTrue();

        assertThat(redis.getExpire(SessionStore.REFRESH_KEY + s.refreshToken())).isLessThanOrEqualTo(before);
        assertThat(sessions.byAccessToken(s.accessToken())).isPresent();
        assertThat(sessions.sessions(user)).extracting(SessionStore.RefreshData::keycloakRefreshToken)
                .containsExactly("kc-refresh-1");
        assertThat(sessions.restoreRefresh(t, withKeycloak(t, "kc-refresh-x"))).isFalse(); // never overwrites
        assertThat(sessions.takeRefresh(s.refreshToken())).isPresent();
        assertThat(sessions.takeRefresh(s.refreshToken())).isEmpty();
    }

    @Test
    void restoredToken_concurrentTakes_onlyOneWins() throws Exception {
        SessionStore.Issued s = login(UUID.randomUUID(), "sid-1");
        SessionStore.Taken t = sessions.takeRefresh(s.refreshToken()).orElseThrow();
        assertThat(sessions.restoreRefresh(t, t.data())).isTrue();

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            Callable<Boolean> take = () -> sessions.takeRefresh(s.refreshToken()).isPresent();
            List<Future<Boolean>> results = pool.invokeAll(java.util.Collections.nCopies(8, take));
            long winners = 0;
            for (Future<Boolean> f : results) {
                winners += f.get() ? 1 : 0;
            }
            assertThat(winners).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void revokeAll_betweenTakeAndRestore_noRestore_nextRefreshRejected_inFlightAccessGone() {
        UUID user = UUID.randomUUID();
        SessionStore.Issued s = login(user, "sid-1");

        SessionStore.Taken t = sessions.takeRefresh(s.refreshToken()).orElseThrow();
        assertThat(sessions.byAccessToken(s.accessToken())).isPresent(); // kept alive while in flight
        sessions.revokeAll(user);
        assertThat(sessions.byAccessToken(s.accessToken())).isEmpty(); // revokeAll reaches the in-flight access

        assertThat(sessions.restoreRefresh(t, withKeycloak(t, "kc-refresh-1"))).isFalse();
        assertThat(sessions.takeRefresh(s.refreshToken())).isEmpty();
        assertThat(sessions.sessions(user)).isEmpty();
    }

    @Test
    void logoutOfTheSession_betweenTakeAndRestore_noRestore_otherSessionUnaffected() {
        UUID user = UUID.randomUUID();
        SessionStore.Issued s1 = login(user, "sid-1");
        SessionStore.Issued s2 = login(user, "sid-2");

        SessionStore.Taken t1 = sessions.takeRefresh(s1.refreshToken()).orElseThrow();
        SessionStore.Taken t2 = sessions.takeRefresh(s2.refreshToken()).orElseThrow();
        sessions.revokeByKeycloakSession(user, "sid-1");

        assertThat(sessions.byAccessToken(s1.accessToken())).isEmpty();
        assertThat(sessions.restoreRefresh(t1, t1.data())).isFalse();
        assertThat(sessions.takeRefresh(s1.refreshToken())).isEmpty();
        assertThat(sessions.byAccessToken(s2.accessToken())).isPresent();
        assertThat(sessions.restoreRefresh(t2, t2.data())).isTrue();
    }

    @Test
    void revokeAll_whileANewPairIsIssued_isDetected() {
        UUID user = UUID.randomUUID();
        SessionStore.Issued s = login(user, "sid-1");
        SessionStore.Taken t = sessions.takeRefresh(s.refreshToken()).orElseThrow();
        assertThat(sessions.unchangedSince(t)).isTrue();

        SessionStore.Issued rotated = login(user, "sid-1");
        sessions.revokeAll(user);

        assertThat(sessions.unchangedSince(t)).isFalse();
        assertThat(sessions.byAccessToken(rotated.accessToken())).isEmpty();
    }

    @Test
    void expiredWhileInFlight_isNotRestored() {
        SessionStore.Issued s = login(UUID.randomUUID(), "sid-1");
        SessionStore.Taken t = sessions.takeRefresh(s.refreshToken()).orElseThrow();
        SessionStore.Taken expired = new SessionStore.Taken(t.refreshToken(), t.data(), t.userEpoch(),
                t.sessionEpoch(), Instant.now().minusSeconds(1));

        assertThat(sessions.restoreRefresh(expired, t.data())).isFalse();
        assertThat(sessions.takeRefresh(s.refreshToken())).isEmpty();
    }
}
