package com.marianciuc.nexifly.logistic.ops;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.routing.Gazetteer;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Fleet catalogue (SCR-408…412, DLG-406…409): vehicle types, vehicles, drivers, depots. */
@Service
public class FleetService {

    private static final Pattern PLATE = Pattern.compile("^[A-Z]{1,3}\\s?[0-9A-Z]{3,5}$");
    private static final Pattern COORDS = Pattern.compile("^\\s*(-?\\d+(?:[.,]\\d+)?)\\s*[,;]\\s*(-?\\d+(?:[.,]\\d+)?)\\s*$");
    private static final EnumSet<TripStatus> UPCOMING = EnumSet.of(TripStatus.DRAFT, TripStatus.APPROVED,
            TripStatus.IN_PROGRESS);

    private final VehicleTypeRepository types;
    private final VehicleRepository vehicles;
    private final DriverRepository drivers;
    private final DepotRepository depots;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final Gazetteer gazetteer;
    private final Json json;
    private final Clock clock;

    public FleetService(VehicleTypeRepository types, VehicleRepository vehicles, DriverRepository drivers,
                        DepotRepository depots, TripRepository trips, TripStopRepository stops, Gazetteer gazetteer,
                        Json json, Clock clock) {
        this.types = types;
        this.vehicles = vehicles;
        this.drivers = drivers;
        this.depots = depots;
        this.trips = trips;
        this.stops = stops;
        this.gazetteer = gazetteer;
        this.json = json;
        this.clock = clock;
    }

    private FleetAudit audit;

    /** Setter-injected: the constructor signature is recorded in the T-ARCH-01 freeze store. */
    @Autowired
    void setAudit(FleetAudit audit) {
        this.audit = audit;
    }

    private static Map<String, Object> vehicleFields(String plate, String typeCode, String depot) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plate", plate);
        m.put("typeCode", typeCode);
        m.put("depot", depot);
        return m;
    }

    private static Map<String, Object> statusField(String status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        return m;
    }

    // ------------------------------------------------------------------------------------------- vehicle types

    public static OpsDtos.VehicleTypeSpec spec(VehicleTypeEn t) {
        return new OpsDtos.VehicleTypeSpec(t.getCode(), t.getLabel(), t.getPayloadKg(), t.getPallets(), t.getLdm(),
                t.getProfile(), t.getRatePerKm().doubleValue(), t.getRatePerHour().doubleValue(), t.getCo2PerKm(),
                t.isSealRequired(), t.isOptional() ? Boolean.TRUE : null);
    }

    @Transactional(readOnly = true)
    public List<OpsDtos.VehicleTypeSpec> vehicleTypes() {
        return types.findAllByOrderBySortOrder().stream().map(FleetService::spec).toList();
    }

    /** DLG-407: affects the next planning runs. */
    @Transactional
    public OpsDtos.VehicleTypeSpec saveVehicleType(String code, OpsDtos.VehicleTypeSpec input) {
        VehicleTypeEn t = types.findById(code).orElseThrow(() -> LogisticsErrors.notFound("Vehicle type"));
        t.setLabel(input.label());
        t.setPayloadKg(input.payloadKg());
        t.setPallets(input.pallets());
        t.setLdm(input.ldm());
        t.setProfile(input.profile());
        t.setRatePerKm(BigDecimal.valueOf(input.ratePerKm()));
        t.setRatePerHour(BigDecimal.valueOf(input.ratePerHour()));
        t.setCo2PerKm(input.co2PerKm());
        t.setSealRequired(input.sealRequired());
        return spec(t);
    }

    // ------------------------------------------------------------------------------------------- vehicles

    private OpsDtos.TripRef nextTrip(UUID vehicleId) {
        LocalDate today = TimeSupport.today(clock);
        return trips.findByVehicleIdOrderByTripDateDesc(vehicleId).stream()
                .filter(t -> UPCOMING.contains(t.getStatus()) && !t.getTripDate().isBefore(today))
                .min(Comparator.comparing(TripEn::getTripDate))
                .map(t -> new OpsDtos.TripRef(t.getNumber(), t.getTripDate().toString())).orElse(null);
    }

    private String status(VehicleEn v) {
        boolean onRoute = trips.findByVehicleIdOrderByTripDateDesc(v.getId()).stream()
                .anyMatch(t -> t.getStatus() == TripStatus.IN_PROGRESS);
        return onRoute ? VehicleStatus.ON_ROUTE.name() : v.getStatus().name();
    }

    private OpsDtos.FleetVehicle fleetVehicle(VehicleEn v) {
        return new OpsDtos.FleetVehicle(v.getSlug(), v.getPlate(), v.getTypeCode(), v.getDescription(), v.getDepotCode(),
                status(v), v.getServiceUntil() == null ? null : v.getServiceUntil().toString(), nextTrip(v.getId()));
    }

    /** A missing vehicle and a vehicle of another carrier answer the same 404 (the key is not repeated). */
    private VehicleEn ownVehicle(CarrierScope scope, String slug) {
        return vehicles.findByCarrierCompanyIdAndSlug(scope.carrierId(), slug)
                .filter(v -> scope.owns(v.getCarrierCompanyId()))
                .orElseThrow(() -> LogisticsErrors.notFound("Vehicle"));
    }

    @Transactional(readOnly = true)
    public List<OpsDtos.FleetVehicle> vehicles(CarrierScope scope) {
        return vehicles.findByCarrierCompanyIdOrderByPlate(scope.carrierId()).stream().map(this::fleetVehicle).toList();
    }

    @Transactional(readOnly = true)
    public OpsDtos.VehicleDetail vehicle(CarrierScope scope, String slug) {
        VehicleEn v = ownVehicle(scope, slug);
        VehicleTypeEn type = types.findById(v.getTypeCode()).orElseThrow();
        LocalDate today = TimeSupport.today(clock);
        YearMonth month = YearMonth.from(today);
        List<TripEn> done = trips.findByVehicleIdOrderByTripDateDesc(v.getId()).stream()
                .filter(t -> t.getStatus() != TripStatus.CANCELLED && t.getStatus() != TripStatus.DRAFT).toList();
        List<TripEn> inMonth = done.stream().filter(t -> YearMonth.from(t.getTripDate()).equals(month)).toList();
        long week = done.stream().filter(t -> !t.getTripDate().isBefore(today.minusDays(6)) && !t.getTripDate().isAfter(today)).count();
        double km = inMonth.stream().mapToDouble(t -> t.getActualKm() != null ? t.getActualKm() : t.getPlannedKm()).sum();
        double fill = inMonth.stream().mapToDouble(t -> t.getPeakWeightKg() / Math.max(1, type.getPayloadKg())).average().orElse(0);
        List<OpsDtos.VehicleTripRow> recent = done.stream().limit(5).map(t -> new OpsDtos.VehicleTripRow(t.getNumber(),
                t.getTripDate().toString(), route(t), Math.round((t.getActualKm() != null ? t.getActualKm() : t.getPlannedKm()) * 10) / 10.0,
                Math.round(t.getPeakWeightKg() / Math.max(1, type.getPayloadKg()) * 100) / 100.0)).toList();
        OpsDtos.FleetVehicle fv = fleetVehicle(v);
        return new OpsDtos.VehicleDetail(fv.id(), fv.plate(), fv.typeCode(), fv.description(), fv.depot(), fv.status(),
                fv.serviceUntil(), fv.nextTrip(), spec(type), month.toString(), inMonth.size(), (int) week,
                Math.round(km * 10) / 10.0, Math.round(fill * 100) / 100.0, recent);
    }

    private String route(TripEn t) {
        StringBuilder sb = new StringBuilder(t.getDepotCode());
        stops.findByTripIdOrderBySeq(t.getId()).stream().filter(s -> s.getKind() == StopKind.DELIVERY)
                .map(s -> s.getPlace() != null ? s.getPlace() : s.getCompany()).distinct()
                .forEach(c -> sb.append(" → ").append(c));
        return sb.toString();
    }

    @Transactional
    public OpsDtos.FleetVehicle createVehicle(CarrierScope scope, OpsDtos.VehicleInput input) {
        return save(scope, Optional.empty(), input);
    }

    @Transactional
    public OpsDtos.FleetVehicle updateVehicle(CarrierScope scope, String slug, OpsDtos.VehicleInput input) {
        return save(scope, Optional.of(ownVehicle(scope, slug)), input);
    }

    /**
     * Takes the vehicle out of the fleet for good (the row stays: trips refer to it). 409 VEHICLE_ALREADY_ASSIGNED while
     * a trip needs it, including a draft of a proposal that could still be approved. Repeating the call is a no-op.
     */
    @Transactional
    public OpsDtos.FleetVehicle retire(CarrierScope scope, String slug) {
        VehicleEn v = ownVehicle(scope, slug);
        if (v.getStatus() == VehicleStatus.RETIRED) {
            return fleetVehicle(v);
        }
        trips.findByVehicleIdOrderByTripDateDesc(v.getId()).stream().filter(t -> UPCOMING.contains(t.getStatus()))
                .findFirst().ifPresent(t -> {
                    throw LogisticsErrors.conflict("VEHICLE_ALREADY_ASSIGNED", json.write(Map.of("plate", v.getPlate(),
                            "date", TimeSupport.dayMonth(t.getTripDate()), "trip", t.getNumber())));
                });
        VehicleStatus was = v.getStatus();
        v.setStatus(VehicleStatus.RETIRED);
        v.setRetiredAt(clock.instant());
        audit.record(scope, "VEHICLE_RETIRED", "VEHICLE", v.getId().toString(), v.getPlate(), statusField(was.name()),
                statusField(VehicleStatus.RETIRED.name()));
        return fleetVehicle(v);
    }

    /** DLG-406: 422 INVALID_PLATE, 409 PLATE_TAKEN (within the carrier's own fleet). */
    private OpsDtos.FleetVehicle save(CarrierScope scope, Optional<VehicleEn> previous, OpsDtos.VehicleInput input) {
        String plate = input.plate().trim().toUpperCase().replaceAll("\\s+", " ");
        if (!PLATE.matcher(plate).matches()) {
            throw LogisticsErrors.unprocessable("INVALID_PLATE", plate);
        }
        VehicleTypeEn type = types.findById(input.typeCode())
                .orElseThrow(() -> LogisticsErrors.unprocessable("VEHICLE_TYPE_UNKNOWN", input.typeCode()));
        depots.findByCarrierCompanyIdAndCode(scope.carrierId(), input.depot())
                .orElseThrow(() -> LogisticsErrors.unprocessable("DEPOT_UNKNOWN", input.depot()));
        String slug = VehicleEn.slugOf(plate);
        vehicles.findByCarrierCompanyIdAndSlug(scope.carrierId(), slug)
                .filter(other -> previous.map(p -> !p.getId().equals(other.getId())).orElse(true))
                .ifPresent(c -> {
                    throw LogisticsErrors.conflict("PLATE_TAKEN", plate);
                });
        Map<String, Object> before = previous.map(p -> vehicleFields(p.getPlate(), p.getTypeCode(), p.getDepotCode()))
                .orElse(null);
        VehicleEn v = previous.orElseGet(() -> {
            VehicleEn n = new VehicleEn();
            n.setId(UUID.randomUUID());
            n.setCarrierCompanyId(scope.carrierId());
            n.setStatus(VehicleStatus.AVAILABLE);
            return n;
        });
        if (v.getTypeCode() == null || !v.getTypeCode().equals(type.getCode())) {
            v.setDescription(type.getLabel());
        }
        v.setPlate(plate);
        v.setSlug(slug);
        v.setTypeCode(type.getCode());
        v.setDepotCode(input.depot());
        vehicles.save(v);
        Map<String, Object> after = vehicleFields(v.getPlate(), v.getTypeCode(), v.getDepotCode());
        if (before == null) {
            after.put("status", v.getStatus().name());
            audit.record(scope, "VEHICLE_CREATED", "VEHICLE", v.getId().toString(), v.getPlate(), null, after);
        } else {
            audit.recordChanges(scope, "VEHICLE_UPDATED", "VEHICLE", v.getId().toString(), v.getPlate(), before, after);
        }
        return fleetVehicle(v);
    }

    // ------------------------------------------------------------------------------------------- drivers

    @Transactional(readOnly = true)
    public List<OpsDtos.FleetDriver> drivers(CarrierScope scope) {
        LocalDate today = TimeSupport.today(clock);
        List<TripEn> active = trips.findByCarrierCompanyIdAndStatusIn(scope.carrierId(), UPCOMING);
        return drivers.findByCarrierCompanyIdOrderByName(scope.carrierId()).stream().map(d -> {
            boolean onRoute = active.stream().anyMatch(t -> d.getId().equals(t.getDriverId()) && t.getStatus() == TripStatus.IN_PROGRESS);
            String next = active.stream().filter(t -> d.getId().equals(t.getDriverId()) && !t.getTripDate().isBefore(today)
                            && t.getStatus() != TripStatus.DRAFT)
                    .min(Comparator.comparing(TripEn::getTripDate)).map(TripEn::getNumber).orElse(null);
            String status = d.getStatus() == DriverStatus.INVITED ? "INVITED" : d.getStatus() == DriverStatus.INACTIVE
                    ? "INACTIVE" : onRoute ? "ON_ROUTE" : "ACTIVE";
            return new OpsDtos.FleetDriver(d.getSlug(), d.getName(), d.getPhone(), d.getEmail(), d.getDepotCode(),
                    status, next, categories(d));
        }).toList();
    }

    private static final java.util.Set<String> LICENCE_CATEGORIES = java.util.Set.of("AM", "A1", "A2", "A", "B1", "B",
            "BE", "C1", "C", "C1E", "CE", "D1", "D", "D1E", "DE", "T");

    private static List<String> categories(DriverEn d) {
        return d.getCategories() == null || d.getCategories().isBlank() ? List.of()
                : List.of(d.getCategories().split(","));
    }

    /**
     * Driver card (WS-6 §5.7): the manager keeps the depot and the licence categories; name, e-mail and status come from
     * the account (users). 404 for a driver of another carrier, 422 {@code DEPOT_UNKNOWN} / {@code DRIVER_CATEGORY_UNKNOWN}.
     */
    @Transactional
    public OpsDtos.FleetDriver updateDriverCard(CarrierScope scope, String slug, OpsDtos.DriverCardInput input) {
        DriverEn d = drivers.findByCarrierCompanyIdAndSlug(scope.carrierId(), slug)
                .filter(x -> scope.owns(x.getCarrierCompanyId())).orElseThrow(() -> LogisticsErrors.notFound("Driver"));
        String depot = input.depot() == null || input.depot().isBlank() ? null : input.depot().trim();
        if (depot != null) {
            depots.findByCarrierCompanyIdAndCode(scope.carrierId(), depot)
                    .orElseThrow(() -> LogisticsErrors.unprocessable("DEPOT_UNKNOWN", depot));
        }
        List<String> cats = (input.categories() == null ? List.<String>of() : input.categories()).stream()
                .map(c -> c.trim().toUpperCase()).filter(c -> !c.isEmpty()).distinct().sorted().toList();
        for (String c : cats) {
            if (!LICENCE_CATEGORIES.contains(c)) {
                throw LogisticsErrors.unprocessable("DRIVER_CATEGORY_UNKNOWN", c);
            }
        }
        Map<String, Object> before = new java.util.LinkedHashMap<>();
        before.put("depot", d.getDepotCode());
        before.put("categories", String.join(",", categories(d)));
        d.setDepotCode(depot);
        d.setCategories(String.join(",", cats));
        d.setUpdatedAt(java.time.Instant.now(clock));
        Map<String, Object> after = new java.util.LinkedHashMap<>();
        after.put("depot", d.getDepotCode());
        after.put("categories", d.getCategories());
        audit.recordChanges(scope, "DRIVER_UPDATED", "DRIVER", d.getId().toString(), d.getName(), before, after);
        boolean onRoute = trips.findByCarrierCompanyIdAndStatusIn(scope.carrierId(), UPCOMING).stream()
                .anyMatch(t -> d.getId().equals(t.getDriverId()) && t.getStatus() == TripStatus.IN_PROGRESS);
        return new OpsDtos.FleetDriver(d.getSlug(), d.getName(), d.getPhone(), d.getEmail(), d.getDepotCode(),
                d.getStatus() == DriverStatus.INVITED ? "INVITED" : d.getStatus() == DriverStatus.INACTIVE ? "INACTIVE"
                        : onRoute ? "ON_ROUTE" : "ACTIVE", null, categories(d));
    }

    /**
     * DLG-408: records the INVITED driver (409 EMAIL_TAKEN). The Keycloak account + invitation e-mail are created by
     * the users service; the profile binds to the account on the driver's first request (same e-mail).
     */
    @Transactional
    public OpsDtos.FleetDriver inviteDriver(CarrierScope scope, OpsDtos.DriverInviteInput input) {
        String email = input.email().trim().toLowerCase();
        if (drivers.findByCarrierCompanyIdAndEmailIgnoreCase(scope.carrierId(), email).isPresent()) {
            throw LogisticsErrors.conflict("EMAIL_TAKEN", email);
        }
        DriverEn d = new DriverEn();
        d.setId(UUID.randomUUID());
        String base = "drv-" + email.split("@")[0].replaceAll("[^a-z0-9]", "");
        String slug = base;
        for (int i = 2; drivers.findByCarrierCompanyIdAndSlug(scope.carrierId(), slug).isPresent(); i++) {
            slug = base + i;
        }
        d.setSlug(slug);
        d.setCarrierCompanyId(scope.carrierId());
        d.setName(input.name().trim());
        d.setPhone(input.phone().trim());
        d.setEmail(email);
        d.setDepotCode(input.depot());
        d.setStatus(DriverStatus.INVITED);
        drivers.save(d);
        return new OpsDtos.FleetDriver(d.getSlug(), d.getName(), d.getPhone(), d.getEmail(), d.getDepotCode(),
                "INVITED", null);
    }

    // ------------------------------------------------------------------------------------------- depots

    @Transactional(readOnly = true)
    public List<OpsDtos.DepotWithVehicles> depots(CarrierScope scope) {
        List<VehicleEn> fleet = vehicles.findByCarrierCompanyIdOrderByPlate(scope.carrierId());
        return depots.findByCarrierCompanyIdOrderByCode(scope.carrierId()).stream()
                .map(d -> new OpsDtos.DepotWithVehicles(d.getCode(), d.getName(), d.getAddress(), d.getLat(), d.getLng(),
                        (int) fleet.stream().filter(v -> v.getDepotCode().equals(d.getCode())).count()))
                .toList();
    }

    /** DLG-409: code = part of the name before `·`; 409 DEPOT_CODE_TAKEN, 422 INVALID_COORDINATES. */
    @Transactional
    public OpsDtos.Depot saveDepot(CarrierScope scope, String existingCode, OpsDtos.DepotInput input) {
        String name = input.name().trim();
        String code = name.split("·")[0].trim().toUpperCase().replaceAll("\\s+", "");
        Optional<DepotEn> clash = depots.findByCarrierCompanyIdAndCode(scope.carrierId(), code);
        if (clash.isPresent() && !code.equals(existingCode)) {
            throw LogisticsErrors.conflict("DEPOT_CODE_TAKEN", code);
        }
        GeoPoint point = coordinates(input);
        DepotEn d = existingCode == null ? null : depots.findByCarrierCompanyIdAndCode(scope.carrierId(), existingCode)
                .orElseThrow(() -> LogisticsErrors.notFound("Depot"));
        Map<String, Object> before = d == null ? null : depotFields(d.getCode(), d.getName(), d.getAddress(), d.getLat(),
                d.getLng());
        if (d == null) {
            d = new DepotEn();
            d.setId(UUID.randomUUID());
            d.setCarrierCompanyId(scope.carrierId());
        } else if (!d.getCode().equals(code)) {
            String old = d.getCode();
            vehicles.findByCarrierCompanyIdOrderByPlate(scope.carrierId()).stream()
                    .filter(v -> v.getDepotCode().equals(old)).forEach(v -> v.setDepotCode(code));
        }
        d.setCode(code);
        d.setName(name);
        d.setAddress(input.address().trim());
        d.setLat(point.lat());
        d.setLng(point.lng());
        depots.save(d);
        audit.recordChanges(scope, "DEPOT_SAVED", "DEPOT", d.getId().toString(), d.getName(), before,
                depotFields(d.getCode(), d.getName(), d.getAddress(), d.getLat(), d.getLng()));
        return new OpsDtos.Depot(d.getCode(), d.getName(), d.getAddress(), d.getLat(), d.getLng());
    }

    private static Map<String, Object> depotFields(String code, String name, String address, double lat, double lng) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("address", address);
        m.put("lat", lat);
        m.put("lng", lng);
        return m;
    }

    private GeoPoint coordinates(OpsDtos.DepotInput input) {
        Matcher m = COORDS.matcher(input.coordinates());
        if (m.matches()) {
            double lat = Double.parseDouble(m.group(1).replace(',', '.'));
            double lng = Double.parseDouble(m.group(2).replace(',', '.'));
            if (Math.abs(lat) <= 90 && Math.abs(lng) <= 180) {
                return new GeoPoint(lat, lng);
            }
        }
        if (!input.coordinates().isBlank()) {
            throw LogisticsErrors.unprocessable("INVALID_COORDINATES", input.coordinates());
        }
        return gazetteer.geocode(input.address()).orElse(Gazetteer.POLAND_CENTRE);
    }

    public static boolean sameCarrier(UUID a, UUID b) {
        return Objects.equals(a, b);
    }
}
