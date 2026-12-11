package com.marianciuc.nexifly.logistic.carrier;

import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.springframework.stereotype.Component;

/**
 * Turns the verified token (company, roles, capabilities) and the local TRANSPORT entitlement into the
 * {@link CarrierScope} a controller passes on (WS-6 §5.2). The carrier is never read from a request. The only reader of
 * {@code platformCarrierId} for requests.
 */
@Component
public class CarrierScopeResolver {

    private static final Set<String> PLATFORM_ROLES =
            Set.of("LOGISTICS_PLANNER", "LOGISTICS_OPERATOR", "HUB_OPERATOR", "PLATFORM_ADMIN");
    private static final Set<String> FLEET_ROLES = Set.of("FLEET_MANAGER", "COMPANY_ADMIN");
    private static final Set<String> DRIVER_ROLES = Set.of("DRIVER", "FLEET_DRIVER");

    private final LogisticsProperties props;
    private final LogisticEntitlements entitlements;

    public CarrierScopeResolver(LogisticsProperties props, LogisticEntitlements entitlements) {
        this.props = props;
        this.entitlements = entitlements;
    }

    /** Scope of a fleet-workspace caller; first matching row of the §5.2 table. */
    public CarrierScope current() {
        CurrentUser user = TenantContext.require();
        UUID company = user.companyId();
        if (company == null) {
            throw denied();
        }
        if (anyOf(user, PLATFORM_ROLES)) {
            if (company.equals(props.platformCarrierId())) {
                return platform(user);
            }
            throw denied();
        }
        boolean platformCompany = user.hasCapability("PLATFORM") || company.equals(props.platformCarrierId());
        if (anyOf(user, FLEET_ROLES) && user.hasCapability("CARRY") && !platformCompany) {
            return partner(user, company);
        }
        if (user.hasRole("COMPANY_ADMIN") && !user.hasCapability("CARRY") && !platformCompany) {
            throw PlanErrors.moduleNotEnabled(PlanModule.TRANSPORT);
        }
        throw denied();
    }

    /**
     * Scope of a driver-app caller: the caller's own company (the platform carrier or a partner whose TRANSPORT module
     * is on). The profile lookup that ties a driver to exactly one carrier is added with the driver slice.
     */
    public CarrierScope forDriver() {
        CurrentUser user = TenantContext.require();
        UUID company = user.companyId();
        if (company == null) {
            throw denied();
        }
        return company.equals(props.platformCarrierId()) ? platform(user) : partner(user, company);
    }

    /** {@link #current()} for fleet roles, {@link #forDriver()} for a caller that only has driver roles. */
    public CarrierScope forCaller() {
        CurrentUser user = TenantContext.require();
        boolean fleet = anyOf(user, PLATFORM_ROLES) || anyOf(user, FLEET_ROLES);
        return !fleet && anyOf(user, DRIVER_ROLES) ? forDriver() : current();
    }

    /** Platform logistics staff; unlike {@link #current()} never throws, for endpoints that are open to everyone. */
    public boolean isPlatformStaff() {
        CurrentUser user = TenantContext.require();
        return anyOf(user, PLATFORM_ROLES) && props.platformCarrierId().equals(user.companyId());
    }

    private CarrierScope platform(CurrentUser user) {
        return new CarrierScope(props.platformCarrierId(), CarrierKind.PLATFORM, user.userId(), user.email());
    }

    private CarrierScope partner(CurrentUser user, UUID company) {
        entitlements.forCompany(company).requireModule(PlanModule.TRANSPORT);
        return new CarrierScope(company, CarrierKind.PARTNER, user.userId(), user.email());
    }

    private static boolean anyOf(CurrentUser user, Set<String> roles) {
        return roles.stream().anyMatch(user::hasRole);
    }

    private static DomainException denied() {
        return CarrierErrors.fleetAccessDenied("No fleet access for this caller");
    }
}
