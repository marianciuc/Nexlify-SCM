package com.marianciuc.nexifly.logistic.ops;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.MutableClock;
import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.carrier.CarrierKind;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Fleet catalogue (SCR-408…412, DLG-406…409): vehicle types, vehicles, drivers and depots with their 4xx rules. */
class FleetServiceTest {

    /** Friday 2026-11-27. */
    static final Instant NOW = Instant.parse("2026-11-27T08:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    static final UUID CARRIER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CarrierScope SCOPE = new CarrierScope(CARRIER, CarrierKind.PLATFORM, null, null);

    final VehicleTypeRepository types = mock(VehicleTypeRepository.class);
    final VehicleRepository vehicleRepo = mock(VehicleRepository.class);
    final DriverRepository driverRepo = mock(DriverRepository.class);
    final DepotRepository depotRepo = mock(DepotRepository.class);
    final TripRepository tripRepo = mock(TripRepository.class);
    final TripStopRepository stopRepo = mock(TripStopRepository.class);
    final FleetAudit audit = mock(FleetAudit.class);
    final FleetService service = withAudit(new FleetService(types, vehicleRepo, driverRepo, depotRepo, tripRepo, stopRepo,
            new Gazetteer(), new Json(tools.jackson.databind.json.JsonMapper.builder().build()), new MutableClock(NOW)));

    private FleetService withAudit(FleetService created) {
        created.setAudit(audit);
        return created;
    }

    final VehicleTypeEn van = TestTypes.van();
    final VehicleTypeEn truck = TestTypes.truck();
    final List<VehicleEn> vehicles = new ArrayList<>();
    final List<DepotEn> depots = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(types.findById(any())).thenReturn(Optional.empty());
        when(types.findById(van.getCode())).thenReturn(Optional.of(van));
        when(types.findById(truck.getCode())).thenReturn(Optional.of(truck));
        when(types.findAllByOrderBySortOrder()).thenReturn(List.of(van, truck));
        when(vehicleRepo.findByCarrierCompanyIdOrderByPlate(CARRIER)).thenReturn(vehicles);
        when(vehicleRepo.findByCarrierCompanyIdAndSlug(eq(CARRIER), anyString())).thenAnswer(inv ->
                vehicles.stream().filter(v -> v.getSlug().equals(inv.getArgument(1))).findFirst());
        when(depotRepo.findByCarrierCompanyIdOrderByCode(CARRIER)).thenReturn(depots);
        when(depotRepo.findByCarrierCompanyIdAndCode(eq(CARRIER), anyString())).thenAnswer(inv ->
                depots.stream().filter(d -> d.getCode().equals(inv.getArgument(1))).findFirst());
        depot("SZZ", 53.43, 14.55);
        depot("WAW", 52.23, 21.01);
    }

    DepotEn depot(String code, double lat, double lng) {
        DepotEn d = new DepotEn();
        d.setId(UUID.randomUUID());
        d.setCode(code);
        d.setName(code + " · Baza");
        d.setAddress("Adres " + code);
        d.setLat(lat);
        d.setLng(lng);
        depots.add(d);
        return d;
    }

    VehicleEn vehicle(String plate, VehicleTypeEn type, String depot) {
        VehicleEn v = new VehicleEn();
        v.setId(UUID.randomUUID());
        v.setPlate(plate);
        v.setSlug(VehicleEn.slugOf(plate));
        v.setCarrierCompanyId(CARRIER);
        v.setTypeCode(type.getCode());
        v.setDescription(type.getLabel());
        v.setDepotCode(depot);
        vehicles.add(v);
        return v;
    }

    TripEn trip(String number, LocalDate date, TripStatus status, UUID vehicleId) {
        TripEn t = new TripEn();
        t.setId(UUID.randomUUID());
        t.setNumber(number);
        t.setTripDate(date);
        t.setStatus(status);
        t.setVehicleId(vehicleId);
        t.setDepotCode("SZZ");
        return t;
    }

    static String code(Throwable e) {
        return ((DomainException) e).getCode();
    }

    // ------------------------------------------------------------------------------------------- types

    @Test
    void vehicleTypesAreListedAndEditable() {
        van.setOptional(true);
        assertThat(service.vehicleTypes()).extracting(OpsDtos.VehicleTypeSpec::code).containsExactly("VAN_3_5T", "TRUCK_12T");
        assertThat(service.vehicleTypes().getFirst().optional()).isTrue();
        assertThat(service.vehicleTypes().get(1).optional()).isNull();

        OpsDtos.VehicleTypeSpec saved = service.saveVehicleType("TRUCK_12T", new OpsDtos.VehicleTypeSpec("ignored",
                "Ciężarówka 12 t", 6500, 16, 7.5, "truck", 3.3, 72.0, 0.8, true, null));
        assertThat(truck.getLabel()).isEqualTo("Ciężarówka 12 t");
        assertThat(truck.getPayloadKg()).isEqualTo(6500);
        assertThat(truck.getRatePerKm()).isEqualByComparingTo("3.3");
        assertThat(truck.isSealRequired()).isTrue();
        assertThat(saved.code()).isEqualTo("TRUCK_12T");
        assertThat(saved.ldm()).isEqualTo(7.5);

        assertThatThrownBy(() -> service.saveVehicleType("BUS", saved))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    // ------------------------------------------------------------------------------------------- vehicles

    @Test
    void vehiclesShowTheirLiveStatusAndNextTrip() {
        VehicleEn busy = vehicle("ZS 1001A", van, "SZZ");
        VehicleEn idle = vehicle("ZS 1002A", truck, "SZZ");
        idle.setStatus(VehicleStatus.SERVICE);
        idle.setServiceUntil(LocalDate.of(2026, 12, 1));
        when(tripRepo.findByVehicleIdOrderByTripDateDesc(busy.getId())).thenReturn(List.of(
                trip("TR-3", TODAY.plusDays(3), TripStatus.APPROVED, busy.getId()),
                trip("TR-2", TODAY.plusDays(1), TripStatus.DRAFT, busy.getId()),
                trip("TR-1", TODAY, TripStatus.IN_PROGRESS, busy.getId()),
                trip("TR-0", TODAY.minusDays(1), TripStatus.APPROVED, busy.getId())));

        List<OpsDtos.FleetVehicle> list = service.vehicles(SCOPE);

        assertThat(list.getFirst().status()).isEqualTo("ON_ROUTE");
        assertThat(list.getFirst().nextTrip()).isEqualTo(new OpsDtos.TripRef("TR-1", "2026-11-27"));
        assertThat(list.getFirst().id()).isEqualTo("zs-1001a");
        assertThat(list.get(1).status()).isEqualTo("SERVICE");
        assertThat(list.get(1).serviceUntil()).isEqualTo("2026-12-01");
        assertThat(list.get(1).nextTrip()).isNull();
    }

    @Test
    void vehicleDetailAggregatesTheMonth() {
        VehicleEn v = vehicle("ZS 1001A", van, "SZZ");
        TripEn t1 = trip("TR-5", TODAY, TripStatus.COMPLETED, v.getId());
        t1.setActualKm(210.0);
        t1.setPeakWeightKg(550);
        TripEn t2 = trip("TR-4", TODAY.minusDays(10), TripStatus.APPROVED, v.getId());
        t2.setPlannedKm(100.04);
        t2.setPeakWeightKg(1100);
        TripEn t3 = trip("TR-3", LocalDate.of(2026, 10, 30), TripStatus.COMPLETED, v.getId());
        t3.setPlannedKm(50);
        TripEn draft = trip("TR-2", TODAY, TripStatus.DRAFT, v.getId());
        TripEn cancelled = trip("TR-1", TODAY, TripStatus.CANCELLED, v.getId());
        when(tripRepo.findByVehicleIdOrderByTripDateDesc(v.getId())).thenReturn(List.of(t1, draft, cancelled, t2, t3));
        TripStopEn d1 = new TripStopEn();
        d1.setKind(StopKind.DELIVERY);
        d1.setCompany("Bałtyk");
        d1.setPlace("Gdańsk");
        TripStopEn d2 = new TripStopEn();
        d2.setKind(StopKind.DELIVERY);
        d2.setCompany("Morska");
        TripStopEn p = new TripStopEn();
        p.setKind(StopKind.PICKUP);
        p.setCompany("Agro-Pol");
        when(stopRepo.findByTripIdOrderBySeq(t1.getId())).thenReturn(List.of(p, d1, d2));

        OpsDtos.VehicleDetail d = service.vehicle(SCOPE, "zs-1001a");

        assertThat(d.month()).isEqualTo("2026-11");
        assertThat(d.tripsMonth()).isEqualTo(2);
        assertThat(d.tripsWeek()).isEqualTo(1);
        assertThat(d.kmMonth()).isEqualTo(310.0);
        assertThat(d.fill()).isEqualTo(0.75);
        assertThat(d.type().code()).isEqualTo("VAN_3_5T");
        assertThat(d.status()).isEqualTo("AVAILABLE");
        assertThat(d.recentTrips()).extracting(OpsDtos.VehicleTripRow::id).containsExactly("TR-5", "TR-4", "TR-3");
        assertThat(d.recentTrips().getFirst().route()).isEqualTo("SZZ → Gdańsk → Morska");
        assertThat(d.recentTrips().getFirst().km()).isEqualTo(210.0);
        assertThat(d.recentTrips().getFirst().fill()).isEqualTo(0.5);
        assertThat(d.recentTrips().get(1).km()).isEqualTo(100.0);

        v.setCarrierCompanyId(UUID.randomUUID());
        assertThatThrownBy(() -> service.vehicle(SCOPE, "zs-1001a")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        assertThatThrownBy(() -> service.vehicle(SCOPE, "zs-none")).satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    @Test
    void newVehicleIsValidatedAndCreatedAvailable() {
        for (String plate : List.of("12345", "ABCD 123", "ZS-12")) {
            assertThatThrownBy(() -> service.createVehicle(SCOPE, new OpsDtos.VehicleInput(null, plate, "VAN_3_5T", "SZZ")))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("INVALID_PLATE"));
        }
        assertThatThrownBy(() -> service.createVehicle(SCOPE, new OpsDtos.VehicleInput(null, "ZS 9999A", "BUS", "SZZ")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("VEHICLE_TYPE_UNKNOWN"));
        assertThatThrownBy(() -> service.createVehicle(SCOPE, new OpsDtos.VehicleInput(null, "ZS 9999A", "VAN_3_5T", "KRK")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPOT_UNKNOWN"));

        OpsDtos.FleetVehicle created = service.createVehicle(SCOPE,
                new OpsDtos.VehicleInput(null, "  zs   9999a ", "VAN_3_5T", "SZZ"));

        ArgumentCaptor<VehicleEn> saved = ArgumentCaptor.forClass(VehicleEn.class);
        verify(vehicleRepo).save(saved.capture());
        VehicleEn v = saved.getValue();
        assertThat(v.getPlate()).isEqualTo("ZS 9999A");
        assertThat(v.getSlug()).isEqualTo("zs-9999a");
        assertThat(v.getCarrierCompanyId()).isEqualTo(CARRIER);
        assertThat(v.getStatus()).isEqualTo(VehicleStatus.AVAILABLE);
        assertThat(v.getDescription()).isEqualTo(van.getLabel());
        assertThat(created.status()).isEqualTo("AVAILABLE");
        assertThat(created.depot()).isEqualTo("SZZ");
    }

    @Test
    void existingVehicleKeepsItsPlateUnlessTakenAndRedescribesOnTypeChange() {
        VehicleEn v = vehicle("ZS 1001A", van, "SZZ");
        v.setDescription("Mój bus");
        vehicle("ZS 2002B", truck, "WAW");

        service.updateVehicle(SCOPE, "zs-1001a", new OpsDtos.VehicleInput(null, "ZS 1001A", "VAN_3_5T", "WAW"));
        assertThat(v.getDepotCode()).isEqualTo("WAW");
        assertThat(v.getDescription()).as("same type keeps the description").isEqualTo("Mój bus");

        service.updateVehicle(SCOPE, "zs-1001a", new OpsDtos.VehicleInput(null, "ZS 1001A", "TRUCK_12T", "WAW"));
        assertThat(v.getDescription()).isEqualTo(truck.getLabel());

        assertThatThrownBy(() -> service.updateVehicle(SCOPE, "zs-1001a", new OpsDtos.VehicleInput(null, "ZS 2002B", "VAN_3_5T", "SZZ")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("PLATE_TAKEN"));
        assertThatThrownBy(() -> service.createVehicle(SCOPE, new OpsDtos.VehicleInput(null, "ZS 2002B", "VAN_3_5T", "SZZ")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("PLATE_TAKEN"));
        assertThatThrownBy(() -> service.updateVehicle(SCOPE, "zs-none", new OpsDtos.VehicleInput(null, "ZS 3003C", "VAN_3_5T", "SZZ")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
    }

    // ------------------------------------------------------------------------------------------- drivers

    DriverEn driver(String name, DriverStatus status) {
        DriverEn d = new DriverEn();
        d.setId(UUID.randomUUID());
        d.setSlug("drv-" + name.toLowerCase());
        d.setName(name);
        d.setStatus(status);
        d.setDepotCode("SZZ");
        return d;
    }

    @Test
    void driversShowStatusAndNextTrip() {
        DriverEn invited = driver("Anna", DriverStatus.INVITED);
        DriverEn driving = driver("Bartek", DriverStatus.ACTIVE);
        DriverEn waiting = driver("Celina", DriverStatus.ACTIVE);
        when(driverRepo.findByCarrierCompanyIdOrderByName(CARRIER)).thenReturn(List.of(invited, driving, waiting));
        TripEn onRoute = trip("TR-7", TODAY, TripStatus.IN_PROGRESS, null);
        onRoute.setDriverId(driving.getId());
        TripEn tomorrow = trip("TR-8", TODAY.plusDays(1), TripStatus.APPROVED, null);
        tomorrow.setDriverId(waiting.getId());
        TripEn later = trip("TR-9", TODAY.plusDays(2), TripStatus.APPROVED, null);
        later.setDriverId(waiting.getId());
        TripEn draft = trip("TR-6", TODAY, TripStatus.DRAFT, null);
        draft.setDriverId(waiting.getId());
        when(tripRepo.findByCarrierCompanyIdAndStatusIn(eq(CARRIER), any())).thenReturn(List.of(onRoute, later, tomorrow, draft));

        List<OpsDtos.FleetDriver> list = service.drivers(SCOPE);

        assertThat(list).extracting(OpsDtos.FleetDriver::status).containsExactly("INVITED", "ON_ROUTE", "ACTIVE");
        assertThat(list).extracting(OpsDtos.FleetDriver::nextTripId).containsExactly(null, "TR-7", "TR-8");
    }

    @Test
    void inviteRecordsAnInvitedDriverWithAUniqueSlug() {
        when(driverRepo.findByCarrierCompanyIdAndEmailIgnoreCase(eq(CARRIER), anyString())).thenReturn(Optional.empty());
        when(driverRepo.findByCarrierCompanyIdAndSlug(eq(CARRIER), anyString())).thenReturn(Optional.empty());
        when(driverRepo.findByCarrierCompanyIdAndSlug(CARRIER, "drv-annanowak")).thenReturn(Optional.of(new DriverEn()));
        when(driverRepo.findByCarrierCompanyIdAndSlug(CARRIER, "drv-annanowak2")).thenReturn(Optional.of(new DriverEn()));

        OpsDtos.FleetDriver d = service.inviteDriver(SCOPE, new OpsDtos.DriverInviteInput(" Anna Nowak ", " 600 100 200 ",
                " Anna.Nowak@Nexlify.PL ", "SZZ"));

        assertThat(d).isEqualTo(new OpsDtos.FleetDriver("drv-annanowak3", "Anna Nowak", "600 100 200",
                "anna.nowak@nexlify.pl", "SZZ", "INVITED", null));
        ArgumentCaptor<DriverEn> saved = ArgumentCaptor.forClass(DriverEn.class);
        verify(driverRepo).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(DriverStatus.INVITED);
        assertThat(saved.getValue().getCarrierCompanyId()).isEqualTo(CARRIER);

        when(driverRepo.findByCarrierCompanyIdAndEmailIgnoreCase(CARRIER, "anna.nowak@nexlify.pl")).thenReturn(Optional.of(new DriverEn()));
        assertThatThrownBy(() -> service.inviteDriver(SCOPE, new OpsDtos.DriverInviteInput("A", "1", "anna.nowak@nexlify.pl", null)))
                .satisfies(e -> assertThat(code(e)).isEqualTo("EMAIL_TAKEN"));
    }

    // ------------------------------------------------------------------------------------------- depots

    @Test
    void depotsCountTheirVehicles() {
        vehicle("ZS 1001A", van, "SZZ");
        vehicle("ZS 1002A", van, "SZZ");
        vehicle("WA 1003A", van, "WAW");
        assertThat(service.depots(SCOPE)).extracting(OpsDtos.DepotWithVehicles::vehicles).containsExactly(2, 1);
    }

    @Test
    void newDepotGetsItsCodeFromTheNameAndParsedCoordinates() {
        OpsDtos.Depot d = service.saveDepot(SCOPE, null, new OpsDtos.DepotInput(null, " krk · Kraków Południe ",
                " ul. Nowa 1, 30-001 Kraków ", "50,06; 19,94"));
        assertThat(d).isEqualTo(new OpsDtos.Depot("KRK", "krk · Kraków Południe", "ul. Nowa 1, 30-001 Kraków", 50.06, 19.94));

        OpsDtos.Depot geocoded = service.saveDepot(SCOPE, null, new OpsDtos.DepotInput(null, "GDA", "Gdańsk", "  "));
        assertThat(geocoded.lat()).isEqualTo(54.3520);

        OpsDtos.Depot centre = service.saveDepot(SCOPE, null, new OpsDtos.DepotInput(null, "XYZ", "Nigdzie", ""));
        assertThat(centre.lat()).isEqualTo(Gazetteer.POLAND_CENTRE.lat());
    }

    @Test
    void depotRulesTakenCodeInvalidCoordinatesAndUnknownDepot() {
        assertThatThrownBy(() -> service.saveDepot(SCOPE, null, new OpsDtos.DepotInput(null, "SZZ · Druga", "x", "")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("DEPOT_CODE_TAKEN"));
        for (String coords : List.of("95, 10", "50, 190", "abc")) {
            assertThatThrownBy(() -> service.saveDepot(SCOPE, null, new OpsDtos.DepotInput(null, "NEW", "x", coords)))
                    .satisfies(e -> assertThat(code(e)).isEqualTo("INVALID_COORDINATES"));
        }
        assertThatThrownBy(() -> service.saveDepot(SCOPE, "KRK", new OpsDtos.DepotInput(null, "KRK", "x", "50.1, 19.9")))
                .satisfies(e -> assertThat(code(e)).isEqualTo("NOT_FOUND"));
        verify(depotRepo, never()).save(any());
    }

    @Test
    void renamingADepotMovesItsVehicles() {
        VehicleEn moved = vehicle("ZS 1001A", van, "SZZ");
        VehicleEn other = vehicle("WA 1003A", van, "WAW");
        DepotEn szz = depots.getFirst();

        service.saveDepot(SCOPE, "SZZ", new OpsDtos.DepotInput("SZZ", "SZC · Szczecin", "ul. Portowa 1", "53.4, 14.5"));

        assertThat(szz.getCode()).isEqualTo("SZC");
        assertThat(moved.getDepotCode()).isEqualTo("SZC");
        assertThat(other.getDepotCode()).isEqualTo("WAW");

        service.saveDepot(SCOPE, "WAW", new OpsDtos.DepotInput("WAW", "WAW · Warszawa", "ul. Nowa", "52.2, 21.0"));
        assertThat(depots.get(1).getName()).isEqualTo("WAW · Warszawa");
        assertThat(other.getDepotCode()).isEqualTo("WAW");
        assertThat(FleetService.sameCarrier(CARRIER, CARRIER)).isTrue();
    }
}
