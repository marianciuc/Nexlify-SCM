package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import com.marianciuc.nexifly.integration.support.Actor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Second line of defence for API-key calls (WS-0b), independent of the gateway: the JWT the gateway signs lives only
 * about a minute, but this service still verifies against its own database that the key's connection exists, belongs
 * to the caller's company and is active, and that the company's plan still has the feature {@code API}. A caller
 * that is not a pure API-key principal (a company admin through the browser) is not affected.
 * <p>The token is also bound to the exact key that was used (claim {@code api_key_hash}): it must be the connection's
 * current key, or the previous key while the rotation grace period lasts. A stale Redis entry written by a racing
 * reconcile therefore cannot revive a rotated-out key; the call fails closed with 401.
 */
public class ApiKeyCallGuard implements HandlerInterceptor {

    private final ConnectionRepository connections;
    static final String KEY_HASH_CLAIM = "api_key_hash";

    private final EntitlementsProjection entitlements;
    private final Clock clock;

    public ApiKeyCallGuard(ConnectionRepository connections, EntitlementsProjection entitlements) {
        this(connections, entitlements, Clock.systemUTC());
    }

    ApiKeyCallGuard(ConnectionRepository connections, EntitlementsProjection entitlements, Clock clock) {
        this.connections = connections;
        this.entitlements = entitlements;
        this.clock = clock;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        check();
        return true;
    }

    void check() {
        UUID connectionId = Actor.apiKeyConnectionId().orElse(null);
        if (connectionId == null) {
            return;
        }
        UUID companyId = Actor.companyId();
        ConnectionEn c = connections.findById(connectionId).orElse(null);
        if (c == null || !c.getCompanyId().equals(companyId) || !c.isActive() || !keyMatches(c)) {
            throw new DomainException("API_KEY_INVALID", HttpStatus.UNAUTHORIZED, "Klucz API jest nieważny lub unieważniony.");
        }
        entitlements.forCompany(companyId).requireFeature(PlanFeature.API);
    }

    private boolean keyMatches(ConnectionEn c) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String used = auth instanceof GatewayAuthenticationToken token
                ? token.jwt().map(jwt -> jwt.getClaimAsString(KEY_HASH_CLAIM)).orElse(null)
                : null;
        if (used == null) {
            return false;
        }
        return used.equals(c.getKeyHash())
                || (used.equals(c.getPreviousKeyHash()) && c.previousKeyValidAt(clock.instant()));
    }
}
