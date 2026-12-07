package com.marianciuc.nexifly.billing.ksef;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefTransientException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * KSeF access tokens per company, in memory only (never persisted, never logged). A token is handed out until
 * {@link #REFRESH_MARGIN} before it expires; then it is renewed with the refresh token, and when KSeF refuses that,
 * the caller's login runs again. One lock per company: concurrent callers wait for a single sign-in instead of each
 * starting their own. A 401 from KSeF drops the entry ({@link #invalidate}, {@link #withToken}); new credentials
 * (context NIP changed, KSeF switched off) drop it through {@link #evict}, which never blocks. A refresh that fails
 * transiently while the current token is still valid keeps the current token.
 */
@Slf4j
@Component
public class KsefTokenCache {

    /** Renew this long before the access token expires. */
    public static final Duration REFRESH_MARGIN = Duration.ofSeconds(60);

    private final ObjectProvider<KsefGateway> gateway;
    private final Clock clock;
    private final Map<UUID, AccessToken> tokens = new ConcurrentHashMap<>();
    private final Map<UUID, ReentrantLock> locks = new ConcurrentHashMap<>();
    /** Bumped by {@link #evict}: a sign-in that started before an eviction does not store its token. */
    private final Map<UUID, AtomicLong> generations = new ConcurrentHashMap<>();

    public KsefTokenCache(ObjectProvider<KsefGateway> gateway, Clock clock) {
        this.gateway = gateway;
        this.clock = clock;
    }

    /**
     * A token for the company valid for at least {@link #REFRESH_MARGIN}: cached, refreshed, or from {@code login}.
     * A caller whose sign-in overlapped an {@link #evict eviction} receives an uncached token made with the previous
     * credentials: a caller that must not act on stale credentials takes its credentials snapshot and its token
     * together (inside {@code login}).
     */
    public AccessToken token(UUID companyId, Supplier<AccessToken> login) {
        AccessToken current = tokens.get(companyId);
        if (fresh(current)) {
            return current;
        }
        ReentrantLock lock = lock(companyId);
        lock.lock();
        try {
            long generation = generation(companyId).get();
            current = tokens.get(companyId);
            if (fresh(current)) {
                return current;
            }
            AccessToken next = current == null ? null : refreshed(companyId, current);
            if (current != null && next == current) {
                return current; // refresh failed transiently, the current token is still valid
            }
            if (next == null) {
                next = login.get();
                if (next == null) {
                    throw new IllegalStateException("The KSeF login returned no token");
                }
                log.debug("KSeF signed in company={} expiresAt={}", companyId, next.expiresAt());
            }
            AccessToken signedIn = next;
            // atomic with evict() on the same map entry: either the eviction is seen here, or it removes this token
            AccessToken kept = tokens.compute(companyId, (k, v) -> generation(k).get() == generation ? signedIn : v);
            if (kept != signedIn) {
                log.debug("KSeF token of company={} not kept: its credentials changed during the sign-in", companyId);
            }
            return next;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Runs {@code call} with the company's token. When KSeF answers 401 ({@code KSEF_UNAUTHORIZED}) the token is
     * dropped and the call runs once more with a new one; a second 401 is thrown (and that token dropped too).
     * As with {@link #token}, a sign-in that overlapped an eviction yields an uncached token made with the previous
     * credentials: take the credentials snapshot and the token together when that matters.
     */
    public <T> T withToken(UUID companyId, Supplier<AccessToken> login, Function<AccessToken, T> call) {
        AccessToken token = token(companyId, login);
        try {
            return call.apply(token);
        } catch (KsefRejectedException e) {
            if (!KsefExceptions.UNAUTHORIZED.equals(e.code())) {
                throw e;
            }
            invalidate(companyId, token);
        }
        AccessToken again = token(companyId, login);
        try {
            return call.apply(again);
        } catch (KsefRejectedException e) {
            if (KsefExceptions.UNAUTHORIZED.equals(e.code())) {
                invalidate(companyId, again);
            }
            throw e;
        }
    }

    /** Drops {@code stale} if it is still the company's cached token (a newer one stays). */
    public void invalidate(UUID companyId, AccessToken stale) {
        if (stale != null && tokens.remove(companyId, stale)) {
            log.debug("KSeF token dropped company={}", companyId);
        }
    }

    /**
     * Drops the company's token: its credentials changed. Never waits (no lock): a sign-in in progress still returns
     * its token to its caller, but does not store it, so the next call signs in with the new credentials.
     */
    public void evict(UUID companyId) {
        tokens.compute(companyId, (k, v) -> {
            generation(k).incrementAndGet();
            return null;
        });
        log.debug("KSeF token evicted company={}", companyId);
    }

    private AccessToken refreshed(UUID companyId, AccessToken current) {
        KsefGateway g = gateway.getIfAvailable();
        if (g == null || current.refreshToken() == null) {
            return null;
        }
        try {
            AccessToken next = g.refresh(current);
            log.debug("KSeF token refreshed company={} expiresAt={}", companyId, next.expiresAt());
            return next;
        } catch (KsefRejectedException e) {
            log.info("KSeF refresh refused company={} code={}: signing in again", companyId, e.code());
            return null;
        } catch (KsefTransientException e) {
            if (current.expiresAt() != null && current.expiresAt().isAfter(clock.instant())) {
                log.debug("KSeF refresh failed company={} code={}: keeping the token until it expires", companyId,
                        e.code());
                return current;
            }
            throw e;
        }
    }

    private AtomicLong generation(UUID companyId) {
        return generations.computeIfAbsent(companyId, k -> new AtomicLong());
    }

    private boolean fresh(AccessToken token) {
        return token != null && token.expiresAt() != null
                && token.expiresAt().isAfter(clock.instant().plus(REFRESH_MARGIN));
    }

    private ReentrantLock lock(UUID companyId) {
        return locks.computeIfAbsent(companyId, k -> new ReentrantLock());
    }
}
