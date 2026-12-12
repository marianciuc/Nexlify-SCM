package com.marianciuc.nexifly.logistic.carrier;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** WS-6 §7.1 {@code GET /scope} through the real security chain and database. */
@AutoConfigureMockMvc
class ScopeControllerIT extends LogisticIntegrationTestBase {

    static final UUID USER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    static final String URL = "/api/v1/logistics/scope";

    @Autowired
    MockMvc mvc;
    @Autowired
    LogisticEntitlements entitlements;
    @Autowired
    ObjectMapper mapper;

    @Test
    @DisplayName("partnerScopeView")
    void partnerScopeView() throws Exception {
        UUID partner = partnerWithTransport();
        vehicle(partner, "AVAILABLE");
        vehicle(partner, "ON_ROUTE");
        vehicle(partner, "RETIRED");
        vehicle(CARRIER, "AVAILABLE");
        pickupPoint(partner, "Mega-Trade Sp. z o.o.");

        mvc.perform(as(partner, "FLEET_MANAGER", "CARRY,SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PARTNER"))
                .andExpect(jsonPath("$.carrierId").value(partner.toString()))
                .andExpect(jsonPath("$.companyName").value("Mega-Trade Sp. z o.o."))
                .andExpect(jsonPath("$.module.enabled").value(true))
                .andExpect(jsonPath("$.activeVehicles").value(2))
                .andExpect(jsonPath("$.pricePerVehicle").value("39.00"));
    }

    @Test
    @DisplayName("partnerWithoutPickupPointHasNoName")
    void partnerWithoutPickupPointHasNoName() throws Exception {
        UUID partner = partnerWithTransport();
        mvc.perform(as(partner, "COMPANY_ADMIN", "CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.companyName").doesNotExist())
                .andExpect(jsonPath("$.activeVehicles").value(0));
    }

    @Test
    @DisplayName("platformScopeView")
    void platformScopeView() throws Exception {
        mvc.perform(as(CARRIER, "LOGISTICS_PLANNER", "CARRY,PLATFORM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PLATFORM"))
                .andExpect(jsonPath("$.carrierId").value(CARRIER.toString()))
                .andExpect(jsonPath("$.module.enabled").value(true));
    }

    @Test
    @DisplayName("withoutModuleIs402")
    void withoutModuleIs402() throws Exception {
        UUID partner = UUID.randomUUID();
        mvc.perform(as(partner, "FLEET_MANAGER", "CARRY"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"))
                .andExpect(jsonPath("$.module").value("TRANSPORT"));
    }

    @Test
    @DisplayName("driverRoleGetsScope")
    void driverRoleGetsScope() throws Exception {
        UUID partner = partnerWithTransport();
        vehicle(partner, "AVAILABLE");
        // a partner driver needs the profile bound to its user id (§5.7)
        jdbc.update("DELETE FROM drivers WHERE user_id = ?", USER);
        jdbc.update("INSERT INTO drivers (id, slug, carrier_company_id, user_id, name, phone, email, status, source) VALUES "
                + "(?, ?, ?, ?, 'Kierowca', '600', 'scope@mega.test', 'ACTIVE', 'ACCOUNT')", UUID.randomUUID(),
                "drv-" + suffix().toLowerCase(), partner, USER);
        mvc.perform(as(partner, "FLEET_DRIVER", "CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PARTNER"))
                .andExpect(jsonPath("$.activeVehicles").value(1));
        mvc.perform(as(CARRIER, "DRIVER", "CARRY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("PLATFORM"));
    }

    @Test
    @DisplayName("otherRolesAreForbiddenAndAnonymousIs401")
    void otherRolesAreForbiddenAndAnonymousIs401() throws Exception {
        mvc.perform(as(UUID.randomUUID(), "PURCHASER", "BUY")).andExpect(status().isForbidden());
        mvc.perform(as(UUID.randomUUID(), "PLATFORM_ADMIN", "PLATFORM"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FLEET_ACCESS_DENIED"));
        mvc.perform(MockMvcRequestBuilders.get(URL)).andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder as(UUID company, String roles,
                                                                                          String capabilities) {
        return MockMvcRequestBuilders.get(URL)
                .header("Authorization", TestJwts.bearer(USER.toString(), company.toString(), roles, capabilities))
                .accept(MediaType.APPLICATION_JSON);
    }

    private UUID partnerWithTransport() {
        UUID partner = UUID.randomUUID();
        entitlements.apply(new EntitlementsPayload(partner, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        return partner;
    }

    private void vehicle(UUID carrier, String status) {
        String plate = "KR " + suffix();
        jdbc.update("""
                INSERT INTO vehicles (id, slug, carrier_company_id, plate, type_code, description, depot_code, status)
                VALUES (?, ?, ?, ?, 'VAN_3_5T', 'van', 'KRK', ?)""",
                UUID.randomUUID(), plate.toLowerCase().replace(' ', '-'), carrier, plate, status);
    }

    private void pickupPoint(UUID owner, String name) {
        jdbc.update("""
                INSERT INTO pickup_points (warehouse_id, owner_company_id, code, company_name, address, lat, lng)
                VALUES (?, ?, ?, ?, 'Krakow', 50.06, 19.94)""", UUID.randomUUID(), owner, "W" + suffix(), name);
    }
}
