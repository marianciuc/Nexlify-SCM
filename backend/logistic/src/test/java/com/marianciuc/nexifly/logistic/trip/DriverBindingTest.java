package com.marianciuc.nexifly.logistic.trip;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.carrier.LogisticEntitlements;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * WS-6 §5.7: which driver profile a driver-app caller gets. A partner driver is bound by {@code user_id} only, the e-mail
 * binding exists on the platform path alone and never reaches a profile of another carrier; an inactive driver has no app.
 */
@AutoConfigureMockMvc
class DriverBindingTest extends LogisticIntegrationTestBase {

    static final String TODAY = "/api/v1/logistics/driver/trip/today";

    @Autowired
    MockMvc mvc;
    @Autowired
    LogisticEntitlements entitlements;

    @Test
    @DisplayName("emailBindingNeverCrossesCarriers")
    void emailBindingNeverCrossesCarriers() throws Exception {
        UUID partner = partnerWithTransport();
        String email = "kierowca-" + suffix().toLowerCase() + "@mega.test";
        UUID profile = profile(partner, null, email, "INVITED");
        // a platform DRIVER token whose e-mail equals the partner's profile
        get(token(UUID.randomUUID(), CARRIER, "DRIVER", email)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DRIVER_NOT_FOUND"));
        // a DRIVER token of some other company (even of the partner's own company)
        UUID otherCompany = partnerWithTransport();
        get(token(UUID.randomUUID(), otherCompany, "DRIVER", email)).andExpect(status().isNotFound());
        get(token(UUID.randomUUID(), partner, "DRIVER", email)).andExpect(status().isNotFound());
        get(token(UUID.randomUUID(), partner, "FLEET_DRIVER", email)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT user_id FROM drivers WHERE id = ?", UUID.class, profile)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM drivers WHERE id = ?", String.class, profile)).isEqualTo("INVITED");
    }

    @Test
    @DisplayName("platformDriverIsBoundByEmailOnFirstUseWithinThePlatform")
    void platformDriverIsBoundByEmailOnFirstUseWithinThePlatform() throws Exception {
        String email = "platform-" + suffix().toLowerCase() + "@nexlify.test";
        UUID profile = profile(CARRIER, null, email, "INVITED");
        UUID user = UUID.randomUUID();
        get(token(user, CARRIER, "DRIVER", email)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT user_id FROM drivers WHERE id = ?", UUID.class, profile)).isEqualTo(user);
        assertThat(jdbc.queryForObject("SELECT status FROM drivers WHERE id = ?", String.class, profile)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("inactiveDriverAppIs404")
    void inactiveDriverAppIs404() throws Exception {
        UUID partner = partnerWithTransport();
        UUID user = UUID.randomUUID();
        UUID profile = profile(partner, user, "x-" + suffix() + "@mega.test", "ACTIVE");
        get(token(user, partner, "FLEET_DRIVER", null)).andExpect(status().isOk());
        jdbc.update("UPDATE drivers SET status = 'INACTIVE' WHERE id = ?", profile);
        get(token(user, partner, "FLEET_DRIVER", null)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DRIVER_NOT_FOUND"));
        // the platform path answers the same
        UUID platformUser = UUID.randomUUID();
        profile(CARRIER, platformUser, "y-" + suffix() + "@nexlify.test", "INACTIVE");
        get(token(platformUser, CARRIER, "DRIVER", null)).andExpect(status().isNotFound());
        // the PoD upload on a real stop of the inactive driver's own running trip is the same 404 DRIVER_NOT_FOUND
        UUID stop = runningTripStop(partner, profile);
        String upload = token(user, partner, "FLEET_DRIVER", null);
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/logistics/driver/stops/{id}/pod/photos", stop)
                        .file(new org.springframework.mock.web.MockMultipartFile("file", new byte[]{1}))
                        .header("Authorization", upload))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DRIVER_NOT_FOUND"));
        // control: the same call of an active driver is not a 404 (the stop is found, the photo is judged)
        jdbc.update("UPDATE drivers SET status = 'ACTIVE' WHERE id = ?", profile);
        assertThat(mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/logistics/driver/stops/{id}/pod/photos", stop)
                        .file(new org.springframework.mock.web.MockMultipartFile("file", new byte[]{1}))
                        .header("Authorization", upload)).andReturn().getResponse().getStatus()).isNotEqualTo(404);
    }

    private UUID runningTripStop(UUID carrier, UUID driver) {
        UUID tripId = UUID.randomUUID();
        UUID stopId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO trips (id, number, carrier_company_id, trip_date, status, plate, vehicle_type_code,
                                   vehicle_description, depot_code, driver_id, driver_name)
                VALUES (?, ?, ?, ?, 'IN_PROGRESS', 'KR 1', 'VAN_3_5T', 'van', 'KRK', ?, 'Kierowca')""", tripId,
                "TW-" + suffix(), carrier, LocalDate.now(), driver);
        jdbc.update("""
                INSERT INTO trip_stops (id, trip_id, seq, kind, company, window_from, window_to, eta, lat, lng, status,
                                        shipment_ids)
                VALUES (?, ?, 1, 'DELIVERY', 'Odbiorca', '07:00', '17:00', '10:00', 50.0, 19.9, 'PENDING', '[]')""",
                stopId, tripId);
        return stopId;
    }

    @Test
    @DisplayName("fleetDriverBindsOnlyByUserId")
    void fleetDriverBindsOnlyByUserId() throws Exception {
        UUID partner = partnerWithTransport();
        String email = "same-" + suffix().toLowerCase() + "@mega.test";
        UUID bound = profile(partner, UUID.randomUUID(), email, "ACTIVE");
        // matching e-mail, another user id
        UUID stranger = UUID.randomUUID();
        get(token(stranger, partner, "FLEET_DRIVER", email)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE user_id = ?", Integer.class, stranger)).isZero();
        // an unbound profile is never claimed through the e-mail either
        String other = "free-" + suffix().toLowerCase() + "@mega.test";
        UUID free = profile(partner, null, other, "INVITED");
        get(token(stranger, partner, "FLEET_DRIVER", other)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT user_id FROM drivers WHERE id = ?", UUID.class, free)).isNull();
        assertThat(bound).isNotNull();
    }

    @Test
    @DisplayName("fleetDriverWithoutModuleIs402")
    void fleetDriverWithoutModuleIs402() throws Exception {
        UUID partner = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        profile(partner, user, "m-" + suffix() + "@mega.test", "ACTIVE");
        get(token(user, partner, "FLEET_DRIVER", null)).andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("MODULE_NOT_ENABLED"));
        entitlements.apply(new EntitlementsPayload(partner, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        get(token(user, partner, "FLEET_DRIVER", null)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("partnerCannotUsePlatformInvitation")
    void partnerCannotUsePlatformInvitation() throws Exception {
        UUID partner = partnerWithTransport();
        for (String role : List.of("FLEET_MANAGER", "COMPANY_ADMIN")) {
            mvc.perform(MockMvcRequestBuilders.post("/api/v1/logistics/drivers/invitations")
                            .header("Authorization", token(UUID.randomUUID(), partner, role, null))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"Anna\",\"phone\":\"600\",\"email\":\"anna-" + suffix() + "@partner.test\"}"))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FLEET_ACCESS_DENIED"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM drivers WHERE carrier_company_id = ?", Integer.class, partner))
                .isZero();
    }

    @Test
    @DisplayName("inactiveDriverCannotBeAssigned")
    void inactiveDriverCannotBeAssigned() throws Exception {
        UUID partner = partnerWithTransport();
        String plate = "KR " + suffix();
        jdbc.update("""
                INSERT INTO vehicles (id, slug, carrier_company_id, plate, type_code, description, depot_code, status)
                VALUES (?, ?, ?, ?, 'VAN_3_5T', 'van', 'KRK', 'AVAILABLE')""", UUID.randomUUID(),
                plate.toLowerCase().replace(' ', '-'), partner, plate);
        String number = "TW-" + suffix();
        jdbc.update("""
                INSERT INTO trips (id, number, carrier_company_id, trip_date, status, plate, vehicle_type_code,
                                   vehicle_description, depot_code)
                VALUES (?, ?, ?, ?, 'DRAFT', ?, 'VAN_3_5T', 'van', 'KRK')""", UUID.randomUUID(), number, partner,
                LocalDate.now().plusDays(5), plate);
        UUID inactive = profile(partner, UUID.randomUUID(), "i-" + suffix() + "@mega.test", "INACTIVE");
        String slug = jdbc.queryForObject("SELECT slug FROM drivers WHERE id = ?", String.class, inactive);
        String body = "{\"plate\":\"" + plate + "\",\"driver\":\"" + slug + "\"}";

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/logistics/trips/{n}/assignment", number)
                        .header("Authorization", token(UUID.randomUUID(), partner, "FLEET_MANAGER", null))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TRIP_NOT_ASSIGNABLE"));
        assertThat(jdbc.queryForObject("SELECT driver_id FROM trips WHERE number = ? AND carrier_company_id = ?", UUID.class,
                number, partner)).isNull();

        jdbc.update("UPDATE drivers SET status = 'ACTIVE' WHERE id = ?", inactive);
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/logistics/trips/{n}/assignment", number)
                        .header("Authorization", token(UUID.randomUUID(), partner, "FLEET_MANAGER", null))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("driverCardKeepsDepotAndCategories")
    void driverCardKeepsDepotAndCategories() throws Exception {
        UUID partner = partnerWithTransport();
        jdbc.update("INSERT INTO depots (id, carrier_company_id, code, name, address, lat, lng) VALUES (?, ?, 'KRK', 'Krakow', "
                + "'ul. 1', 50.0, 19.9)", UUID.randomUUID(), partner);
        UUID id = profile(partner, UUID.randomUUID(), "c-" + suffix() + "@mega.test", "ACTIVE");
        String slug = jdbc.queryForObject("SELECT slug FROM drivers WHERE id = ?", String.class, id);
        String auth = token(UUID.randomUUID(), partner, "FLEET_MANAGER", null);
        mvc.perform(MockMvcRequestBuilders.put("/api/v1/logistics/drivers/{s}", slug).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"depot\":\"KRK\",\"categories\":[\"c\",\"B\"]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.depot").value("KRK"))
                .andExpect(jsonPath("$.categories[0]").value("B")).andExpect(jsonPath("$.categories[1]").value("C"));
        mvc.perform(MockMvcRequestBuilders.put("/api/v1/logistics/drivers/{s}", slug).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"depot\":\"NOPE\",\"categories\":[]}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(MockMvcRequestBuilders.put("/api/v1/logistics/drivers/{s}", slug).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"categories\":[\"Z9\"]}"))
                .andExpect(status().isUnprocessableEntity());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fleet_audit WHERE entity_id = ? AND action = 'DRIVER_UPDATED'",
                Integer.class, id.toString())).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------------- fixtures

    private ResultActions get(String auth) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(TODAY).header("Authorization", auth));
    }

    private static String token(UUID user, UUID company, String role, String email) {
        return TestJwts.builder().userId(user).companyId(company).roles(role).capabilities("CARRY").email(email).bearer();
    }

    private UUID partnerWithTransport() {
        UUID partner = UUID.randomUUID();
        entitlements.apply(new EntitlementsPayload(partner, 1, "MAGAZYN", List.of("TRANSPORT"), List.of(), 3, 3, null));
        return partner;
    }

    private UUID profile(UUID carrier, UUID user, String email, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO drivers (id, slug, carrier_company_id, user_id, name, phone, email, status, source) "
                + "VALUES (?, ?, ?, ?, 'Kierowca', '600', ?, ?, 'ACCOUNT')", id, "drv-" + suffix().toLowerCase(), carrier, user,
                email, status);
        return id;
    }
}
