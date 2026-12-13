package com.marianciuc.nexifly.logistic.carrier;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import com.marianciuc.nexifly.commons.security.GatewayAuthenticationToken;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** WS-6 §5.2: the table of {@link CarrierScopeResolver#current()} row by row. */
class CarrierScopeResolverTest {

    static final UUID PLATFORM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID PARTNER = UUID.fromString("00000000-0000-0000-0000-000000000030");
    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    final LogisticsProperties props = new LogisticsProperties(PLATFORM, null, null, null, null, null);
    final LogisticEntitlements entitlements = mock(LogisticEntitlements.class);
    final DriverAccounts accounts = mock(DriverAccounts.class);
    final CarrierScopeResolver resolver = new CarrierScopeResolver(props, entitlements, accounts);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("plannerOnPlatformIsPlatform")
    void plannerOnPlatformIsPlatform() {
        caller(PLATFORM, "LOGISTICS_PLANNER", "CARRY", "PLATFORM");
        CarrierScope scope = resolver.current();
        assertThat(scope.kind()).isEqualTo(CarrierKind.PLATFORM);
        assertThat(scope.carrierId()).isEqualTo(PLATFORM);
        assertThat(scope.actorId()).isEqualTo(USER);
        assertThat(scope.actorEmail()).isEqualTo("anna@nexlify.test");
    }

    @Test
    @DisplayName("platformRoleOnOtherCompanyIs403FleetAccessDenied")
    void platformRoleOnOtherCompanyIs403FleetAccessDenied() {
        for (String role : List.of("LOGISTICS_PLANNER", "LOGISTICS_OPERATOR", "HUB_OPERATOR", "PLATFORM_ADMIN")) {
            caller(PARTNER, role, "CARRY");
            assertDenied();
        }
    }

    @Test
    @DisplayName("platformAdminOnPlatformIsPlatformOnly")
    void platformAdminOnPlatformIsPlatformOnly() {
        caller(PLATFORM, "PLATFORM_ADMIN", "PLATFORM");
        assertThat(resolver.current().kind()).isEqualTo(CarrierKind.PLATFORM);
    }

    @Test
    @DisplayName("platformAdminElsewhereIs403")
    void platformAdminElsewhereIs403() {
        caller(PARTNER, "PLATFORM_ADMIN", "PLATFORM");
        assertDenied();
    }

    @Test
    @DisplayName("fleetManagerWithCarryAndModuleIsPartner")
    void fleetManagerWithCarryAndModuleIsPartner() {
        withTransport(true);
        caller(PARTNER, "FLEET_MANAGER", "CARRY", "SELL");
        CarrierScope scope = resolver.current();
        assertThat(scope.kind()).isEqualTo(CarrierKind.PARTNER);
        assertThat(scope.carrierId()).isEqualTo(PARTNER);
        assertThat(scope.actorId()).isEqualTo(USER);
        assertThat(scope.actorEmail()).isEqualTo("anna@nexlify.test");
    }

    @Test
    @DisplayName("companyAdminWithCarryAndModuleIsPartner")
    void companyAdminWithCarryAndModuleIsPartner() {
        withTransport(true);
        caller(PARTNER, "COMPANY_ADMIN", "CARRY", "SELL");
        assertThat(resolver.current().carrierId()).isEqualTo(PARTNER);
    }

    @Test
    @DisplayName("carryWithoutModuleIs402Transport")
    void carryWithoutModuleIs402Transport() {
        withTransport(false);
        caller(PARTNER, "FLEET_MANAGER", "CARRY");
        assertModuleOff();
    }

    @Test
    @DisplayName("companyAdminWithoutCarryIs402")
    void companyAdminWithoutCarryIs402() {
        caller(PARTNER, "COMPANY_ADMIN", "SELL");
        assertModuleOff();
    }

    @Test
    @DisplayName("fleetManagerWithoutCarryIs403")
    void fleetManagerWithoutCarryIs403() {
        caller(PARTNER, "FLEET_MANAGER", "SELL");
        assertDenied();
    }

    @Test
    @DisplayName("purchaserIs403")
    void purchaserIs403() {
        caller(PARTNER, "PURCHASER", "BUY");
        assertDenied();
    }

    @Test
    @DisplayName("platformCompanyWithFleetManagerRoleIsNotPartner")
    void platformCompanyWithFleetManagerRoleIsNotPartner() {
        withTransport(true);
        caller(PLATFORM, "FLEET_MANAGER", "CARRY", "PLATFORM");
        assertDenied();
        caller(PLATFORM, "COMPANY_ADMIN", "CARRY", "PLATFORM");
        assertDenied();
        caller(PLATFORM, "COMPANY_ADMIN", "PLATFORM");
        assertDenied();
        // the platform company id alone is enough, without the PLATFORM capability in the token
        caller(PLATFORM, "FLEET_MANAGER", "CARRY");
        assertDenied();
        caller(PLATFORM, "COMPANY_ADMIN", "CARRY");
        assertDenied();
        caller(PLATFORM, "COMPANY_ADMIN", "SELL");
        assertDenied();
    }

    @Test
    @DisplayName("requirePlatformOnPartnerIs403")
    void requirePlatformOnPartnerIs403() {
        withTransport(true);
        caller(PARTNER, "FLEET_MANAGER", "CARRY");
        CarrierScope partner = resolver.current();
        assertThatThrownBy(partner::requirePlatform).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("FLEET_ACCESS_DENIED");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        });
    }

    @Test
    @DisplayName("callerWithoutCompanyIs403")
    void callerWithoutCompanyIs403() {
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(
                new CurrentUser(USER, null, Set.of("LOGISTICS_PLANNER"), Set.of(), null),
                List.of(new SimpleGrantedAuthority("ROLE_LOGISTICS_PLANNER"))));
        assertDenied();
    }

    @Test
    @DisplayName("driverOfPlatformAndOfPartner")
    void driverOfPlatformAndOfPartner() {
        caller(PLATFORM, "DRIVER", "CARRY");
        assertThat(resolver.forDriver().kind()).isEqualTo(CarrierKind.PLATFORM);
        assertThat(resolver.forCaller().kind()).isEqualTo(CarrierKind.PLATFORM);

        withTransport(true);
        when(accounts.profileOf(USER)).thenReturn(java.util.Optional.of(new DriverAccounts.Profile(PARTNER, "ACTIVE")));
        caller(PARTNER, "FLEET_DRIVER", "CARRY");
        assertThat(resolver.forDriver().carrierId()).isEqualTo(PARTNER);
        assertThat(resolver.forCaller().kind()).isEqualTo(CarrierKind.PARTNER);

        withTransport(false);
        assertThatThrownBy(resolver::forDriver).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getCode()).isEqualTo("MODULE_NOT_ENABLED"));

        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(
                new CurrentUser(USER, null, Set.of("FLEET_DRIVER"), Set.of(), null),
                List.of(new SimpleGrantedAuthority("ROLE_FLEET_DRIVER"))));
        assertDenied();
    }

    private void assertDenied() {
        assertThatThrownBy(resolver::current).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("FLEET_ACCESS_DENIED");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        });
    }

    private void assertModuleOff() {
        assertThatThrownBy(resolver::current).isInstanceOfSatisfying(DomainException.class, e -> {
            assertThat(e.getCode()).isEqualTo("MODULE_NOT_ENABLED");
            assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
            assertThat(e.getProperties()).containsEntry("module", "TRANSPORT");
        });
    }

    private void withTransport(boolean on) {
        Entitlements e = new EntitlementsPayload(PARTNER, 1, "MAGAZYN", on ? List.of(PlanModule.TRANSPORT.name()) : List.of(),
                List.of(), 3, 3, null).toEntitlements();
        when(entitlements.forCompany(any())).thenReturn(e);
    }

    private static void caller(UUID company, String role, String... capabilities) {
        SecurityContextHolder.getContext().setAuthentication(new GatewayAuthenticationToken(
                new CurrentUser(USER, company, Set.of(role), Set.of(capabilities), "anna@nexlify.test"),
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
