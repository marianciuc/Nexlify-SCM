package com.marianciuc.nexifly.inventory.location;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@link LocationService#activeOf}: the one-query form of {@code require} used when a stocktake is posted. */
class LocationActiveOfIT extends LocationItBase {

    @Autowired
    LocationService service;

    @Test
    void returnsOnlyActiveLocationsOfTheOwnWarehouse() throws Exception {
        newCompany(true);
        UUID a = product("AO-1");
        receive(a, "B1", 1, "A-01");
        receive(a, "B2", 1, "A-02");
        UUID active = jdbc.queryForObject("SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-01'",
                UUID.class, whId);
        UUID inactive = jdbc.queryForObject("SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-02'",
                UUID.class, whId);
        jdbc.update("UPDATE warehouse_locations SET active = false WHERE id = ?", inactive);
        UUID otherWh = warehouse(company, "P" + company.toString().substring(0, 6).toUpperCase());
        UUID foreignPlace = jdbc.queryForObject("SELECT id FROM warehouse_locations WHERE warehouse_id = ? AND is_default",
                UUID.class, otherWh);

        var found = service.activeOf(company, whId, List.of(active, inactive, foreignPlace, UUID.randomUUID()));
        assertThat(found.keySet()).containsExactly(active);
        assertThat(service.activeOf(company, whId, List.of())).isEmpty();
        // a stocktake line without a location id must not break the lookup
        assertThat(service.activeOf(company, whId, java.util.Arrays.asList(active, null, null)).keySet())
                .containsExactly(active);
        assertThat(service.activeOf(company, whId, java.util.Collections.singletonList(null))).isEmpty();
        assertThat(service.activeOf(UUID.randomUUID(), whId, List.of(active))).isEmpty();
    }
}
