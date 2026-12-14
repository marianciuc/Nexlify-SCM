package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** {@code crewExtraCost} (overnight allowances / second driver) reaches both the plan and the trip views. */
class PlanningViewsCrewCostTest {

    VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    PlanningViews views = new PlanningViews(mock(TripRepository.class), mock(TripStopRepository.class),
            mock(ShipmentRepository.class), types, mock(VehicleRepository.class), mock(DepotRepository.class),
            mock(Json.class));

    TripEn trip(BigDecimal crewExtra) {
        VehicleTypeEn type = new VehicleTypeEn();
        type.setCode("SEMI-13");
        type.setPlanClass("SEMI");
        type.setPayloadKg(24_000);
        type.setPallets(33);
        type.setLdm(13.6);
        when(types.findById("SEMI-13")).thenReturn(Optional.of(type));
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber("TR-0042");
        t.setTripDate(LocalDate.of(2026, 11, 27));
        t.setVehicleTypeCode("SEMI-13");
        t.setCrewMode(CrewMode.OVERNIGHT_REST);
        t.setRestMinutes(660);
        t.setCrewExtraCost(crewExtra);
        return t;
    }

    @Test
    void planTripAndTripCarryTheCrewExtraCost() {
        TripEn t = trip(new BigDecimal("245.555"));
        assertThat(views.planTrip(t, List.of(), Map.of()).crewExtraCost()).isEqualTo(245.56);
        var trip = views.trip(t, List.of(), Map.of());
        assertThat(trip.crewExtraCost()).isEqualTo(245.56);
        assertThat(trip.crewMode()).isEqualTo("OVERNIGHT_REST");
        assertThat(trip.restMinutes()).isEqualTo(660);
    }

    @Test
    void missingCrewExtraCostIsZero() {
        assertThat(views.planTrip(trip(null), List.of(), Map.of()).crewExtraCost()).isZero();
    }
}
