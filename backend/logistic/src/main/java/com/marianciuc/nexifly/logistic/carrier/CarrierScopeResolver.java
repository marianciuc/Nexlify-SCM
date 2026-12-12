package com.marianciuc.nexifly.logistic.carrier;

import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.springframework.http.HttpStatus;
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
    private final DriverAccounts accounts;

    public CarrierScopeResolver(LogisticsProperties props, LogisticEntitlements entitlements, DriverAccounts accounts) {
        this.props = props;
        this.entitlements = entitlements;
        this.accounts = accounts;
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
     * Scope of a driver-app caller (WS-6 §5.7). A {@code DRIVER} of the platform company works on the platform path (the
     * profile is resolved by {@code DriverBinding}). Everyone else - {@code FLEET_DRIVER} of a partner - needs a profile
     * bound to the caller's own {@code user_id} that belongs to the token's company and is not {@code INACTIVE}; the
     * e-mail never binds a partner driver. No profile, a foreign one or an inactive one: 404 {@code DRIVER_NOT_FOUND};
     * then the carrier's TRANSPORT module is checked (402).
     */
    public CarrierScope forDriver() {
        CurrentUser user = TenantContext.require();
        UUID company = user.companyId();
        if (company == null) {
            throw denied();
        }
        boolean platformCompany = company.equals(props.platformCarrierId());
        if (platformCompany && user.hasRole("DRIVER")) {
            return platform(user);
        }
        boolean own = !platformCompany && user.userId() != null && accounts.profileOf(user.userId())
                .filter(p -> company.equals(p.carrierId()) && !"INACTIVE".equals(p.status())).isPresent();
        if (!own) {
            throw new DomainException("DRIVER_NOT_FOUND", HttpStatus.NOT_FOUND, "No driver profile for this account");
        }
        return partner(user, company);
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
