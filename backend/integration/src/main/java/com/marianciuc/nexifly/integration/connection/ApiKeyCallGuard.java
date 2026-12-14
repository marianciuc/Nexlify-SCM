package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.PlanFeature;
import com.marianciuc.nexifly.integration.plan.EntitlementsProjection;
import com.marianciuc.nexifly.integration.support.Actor;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Second line of defence for API-key calls (WS-0b), independent of the gateway: the JWT the gateway signs lives only
 * about a minute, but this service still verifies against its own database that the key's connection exists, belongs
 * to the caller's company and is active, and that the company's plan still has the feature {@code API}. A caller
 * that is not a pure API-key principal (a company admin through the browser) is not affected.
 */
public class ApiKeyCallGuard implements HandlerInterceptor {

    private final ConnectionRepository connections;
    private final EntitlementsProjection entitlements;

    public ApiKeyCallGuard(ConnectionRepository connections, EntitlementsProjection entitlements) {
        this.connections = connections;
        this.entitlements = entitlements;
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
        if (c == null || !c.getCompanyId().equals(companyId) || !c.isActive()) {
            throw new DomainException("API_KEY_INVALID", HttpStatus.UNAUTHORIZED, "Klucz API jest nieważny lub unieważniony.");
        }
        entitlements.forCompany(companyId).requireFeature(PlanFeature.API);
    }
}
