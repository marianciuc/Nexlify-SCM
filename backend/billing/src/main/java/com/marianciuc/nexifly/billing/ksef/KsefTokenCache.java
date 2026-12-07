package com.marianciuc.nexifly.billing.ksef;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;

import com.marianciuc.nexifly.billing.ksef.KsefExceptions.KsefRejectedException;
import com.marianciuc.nexifly.billing.ksef.KsefGateway.AccessToken;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * KSeF access tokens per company, in memory only (never persisted, never logged). A token is handed out until
 * {@link #REFRESH_MARGIN} before it expires; then it is renewed with the refresh token, and when KSeF refuses that,
 * the caller's login runs again. One lock per company: concurrent callers wait for a single sign-in instead of each
 * starting their own. A 401 from KSeF drops the entry ({@link #invalidate}, {@link #withToken}); new credentials
 * (context NIP changed, KSeF switched off) drop it through {@link #evict}.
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

    public KsefTokenCache(ObjectProvider<KsefGateway> gateway, Clock clock) {
        this.gateway = gateway;
        this.clock = clock;
    }

    /** A token for the company valid for at least {@link #REFRESH_MARGIN}: cached, refreshed, or from {@code login}. */
    public AccessToken token(UUID companyId, Supplier<AccessToken> login) {
        AccessToken current = tokens.get(companyId);
        if (fresh(current)) {
            return current;
        }
        ReentrantLock lock = lock(companyId);
        lock.lock();
        try {
            current = tokens.get(companyId);
            if (fresh(current)) {
                return current;
            }
            AccessToken next = current == null ? null : refreshed(companyId, current);
            if (next == null) {
                next = login.get();
                if (next == null) {
                    throw new IllegalStateException("The KSeF login returned no token");
                }
                log.debug("KSeF signed in company={} expiresAt={}", companyId, next.expiresAt());
            }
            tokens.put(companyId, next);
            return next;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Runs {@code call} with the company's token. When KSeF answers 401 ({@code KSEF_UNAUTHORIZED}) the token is
     * dropped and the call runs once more with a new one; a second 401 is thrown (and that token dropped too).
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

    /** Drops the company's token: its credentials changed. Waits for a sign-in in progress, so none outlives this. */
    public void evict(UUID companyId) {
        ReentrantLock lock = lock(companyId);
        lock.lock();
        try {
            if (tokens.remove(companyId) != null) {
                log.debug("KSeF token evicted company={}", companyId);
            }
        } finally {
            lock.unlock();
        }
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
        }
    }

    private boolean fresh(AccessToken token) {
        return token != null && token.expiresAt() != null
                && token.expiresAt().isAfter(clock.instant().plus(REFRESH_MARGIN));
    }

    private ReentrantLock lock(UUID companyId) {
        return locks.computeIfAbsent(companyId, k -> new ReentrantLock());
    }
}
