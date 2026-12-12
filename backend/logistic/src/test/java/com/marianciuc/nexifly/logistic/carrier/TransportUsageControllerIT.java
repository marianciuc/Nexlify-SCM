package com.marianciuc.nexifly.logistic.carrier;

import java.util.UUID;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.logistic.it.LogisticIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** WS-6 §5.8 internal transport usage of one carrier, read by users. */
@AutoConfigureMockMvc
class TransportUsageControllerIT extends LogisticIntegrationTestBase {

    @Autowired
    MockMvc mvc;

    private static String url(UUID company) {
        return "/api/v1/internal/logistics/companies/" + company + "/transport-usage";
    }

    @Test
    @DisplayName("countsOnlyThatCarrier")
    void countsOnlyThatCarrier() throws Exception {
        UUID mine = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        vehicle(mine, "AVAILABLE");
        vehicle(mine, "ON_ROUTE");
        vehicle(mine, "RETIRED");
        vehicle(other, "AVAILABLE");
        trip(mine, "APPROVED");
        trip(mine, "IN_PROGRESS");
        trip(mine, "DRAFT");
        trip(mine, "COMPLETED");
        trip(other, "APPROVED");
        shipment(mine, "PLANNED");
        shipment(mine, "PICKED_UP");
        shipment(mine, "READY_FOR_PLANNING");
        shipment(mine, "AWAITING_READINESS");
        shipment(mine, "DELIVERY_FAILED");
        shipment(mine, "DELIVERED");
        shipment(mine, "CANCELLED");
        shipment(other, "PLANNED");

        mvc.perform(MockMvcRequestBuilders.get(url(mine)).header("Authorization", TestJwts.system()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeVehicles").value(2))
                .andExpect(jsonPath("$.openTrips").value(2))
                .andExpect(jsonPath("$.openShipments").value(4));
        mvc.perform(MockMvcRequestBuilders.get(url(UUID.randomUUID())).header("Authorization", TestJwts.system()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeVehicles").value(0))
                .andExpect(jsonPath("$.openTrips").value(0))
                .andExpect(jsonPath("$.openShipments").value(0));
    }

    @Test
    @DisplayName("userTokenIs403")
    void userTokenIs403() throws Exception {
        UUID mine = UUID.randomUUID();
        for (String roles : new String[] {"COMPANY_ADMIN", "FLEET_MANAGER", "PLATFORM_ADMIN"}) {
            mvc.perform(MockMvcRequestBuilders.get(url(mine)).header("Authorization",
                    TestJwts.bearer(UUID.randomUUID().toString(), mine.toString(), roles, "CARRY,PLATFORM")))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(MockMvcRequestBuilders.get(url(mine))).andExpect(status().isUnauthorized());
    }

    private void vehicle(UUID carrier, String status) {
        String plate = "KR " + suffix();
        jdbc.update("""
                INSERT INTO vehicles (id, slug, carrier_company_id, plate, type_code, description, depot_code, status)
                VALUES (?, ?, ?, ?, 'VAN_3_5T', 'van', 'KRK', ?)""",
                UUID.randomUUID(), plate.toLowerCase().replace(' ', '-'), carrier, plate, status);
    }

    private void trip(UUID carrier, String status) {
        jdbc.update("""
                INSERT INTO trips (id, number, carrier_company_id, trip_date, status, plate, vehicle_type_code,
                                   vehicle_description, depot_code)
                VALUES (?, ?, ?, DATE '2026-12-08', ?, 'KR 1', 'VAN_3_5T', 'van', 'KRK')""",
                UUID.randomUUID(), "TU-" + suffix(), carrier, status);
    }

    private void shipment(UUID carrier, String status) {
        jdbc.update("""
                INSERT INTO shipments (id, number, kind, carrier_company_id, sender_name, receiver_name, pickup_lat, pickup_lng,
                                       dropoff_lat, dropoff_lng, window_from, window_to, pool_date, status)
                VALUES (?, ?, 'ORDER', ?, 'S', 'R', 50.0, 19.9, 50.1, 20.0,
                        TIMESTAMPTZ '2026-12-09 08:00+01', TIMESTAMPTZ '2026-12-09 16:00+01', DATE '2026-12-09', ?)""",
                UUID.randomUUID(), "TU-" + suffix(), carrier, status);
    }
}
