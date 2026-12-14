package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos.PlanPallet;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos.StopShipment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

/** Entities → `planning-types.ts` shapes. */
@Component
public class PlanningViews {

    private static final TypeReference<List<PlanningDtos.UnassignedShipment>> UNASSIGNED = new TypeReference<>() {
    };

    private final TripRepository trips;
    private final TripStopRepository stops;
    private final ShipmentRepository shipments;
    private final VehicleTypeRepository types;
    private final VehicleRepository vehicles;
    private final DepotRepository depots;
    private final Json json;

    public PlanningViews(TripRepository trips, TripStopRepository stops, ShipmentRepository shipments,
                         VehicleTypeRepository types, VehicleRepository vehicles, DepotRepository depots, Json json) {
        this.trips = trips;
        this.stops = stops;
        this.shipments = shipments;
        this.types = types;
        this.vehicles = vehicles;
        this.depots = depots;
        this.json = json;
    }

    public PlanningDtos.PlanningRun run(PlanningRunEn run) {
        List<TripEn> runTrips = trips.findByRunIdOrderByRouteSlot(run.getId()).stream()
                .filter(t -> t.getStatus() != TripStatus.CANCELLED || run.getStatus() != null)
                .toList();
        Map<UUID, List<TripStopEn>> stopsByTrip = stopsOf(runTrips);
        Map<String, ShipmentEn> byId = shipmentsOf(stopsByTrip.values().stream().flatMap(List::stream).toList());
        List<PlanningDtos.PlanTrip> planTrips = runTrips.stream()
                .map(t -> planTrip(t, stopsByTrip.getOrDefault(t.getId(), List.of()), byId))
                .toList();
        List<PlanningDtos.UnassignedShipment> unassigned = json.read(run.getUnassigned(), UNASSIGNED);
        return new PlanningDtos.PlanningRun(
                String.valueOf(run.getId()), run.getId().intValue(), run.getDeliveryDate().toString(),
                run.getStatus().name(), run.getTrigger().name(), run.getMatrixSource().name(),
                run.getCreatedAt().toString(), run.getComputedAt() == null ? null : run.getComputedAt().toString(),
                json.read(run.getParams(), PlanningDtos.PlanningParams.class), run.getShipmentsCount(), planTrips,
                unassigned == null ? List.of() : unassigned, money(run.getSoloCost()), round1(run.getNaiveKm()),
                round1(run.getCo2Kg()), round1(run.getNaiveCo2Kg()), run.getRejectReason(), run.getRejectComment(),
                run.getError(), run.getStatus().inProgress() ? run.getProgress() : null, run.getRequestedByEmail(),
                run.getDecidedByEmail());
    }

    public PlanningDtos.PlanTrip planTrip(TripEn t, List<TripStopEn> tripStops, Map<String, ShipmentEn> byId) {
        VehicleTypeEn type = types.findById(t.getVehicleTypeCode()).orElseThrow();
        List<TripStopEn> ordered = tripStops.stream().sorted(Comparator.comparingInt(TripStopEn::getSeq)).toList();
        return new PlanningDtos.PlanTrip(t.getNumber(), t.getRouteSlot(), type.getPlanClass(), t.getPlate(),
                t.getDriverName(), round1(t.getPlannedKm()), t.getPlannedDurationMin(), money(t.getPlannedCost()),
                round1(t.getPeakWeightKg()), type.getPayloadKg(), round1(t.getPeakLdm()), type.getLdm(),
                ordered.stream().map(s -> planStop(s, byId)).toList(), slots(ordered, type.getPallets()),
                costShares(ordered, byId), t.getCrewMode().name(), t.getRestMinutes(), money(t.getCrewExtraCost()),
                depotOf(t));
    }

    /**
     * Base coordinates for the map. Planned km already includes the out and return legs; without this the
     * client can only draw the stops.
     */
    private PlanningDtos.PlanDepot depotOf(TripEn t) {
        if (t.getCarrierCompanyId() == null || t.getDepotCode() == null || t.getDepotCode().isBlank()) {
            return null;
        }
        Optional<DepotEn> found = depots.findByCarrierCompanyIdAndCode(t.getCarrierCompanyId(), t.getDepotCode());
        if (found == null || found.isEmpty()) {
            return null;
        }
        DepotEn depot = found.get();
        return new PlanningDtos.PlanDepot(depot.getCode(), depot.getName(), depot.getLat(), depot.getLng());
    }

    public PlanningDtos.PlanStop planStop(TripStopEn s, Map<String, ShipmentEn> byId) {
        return new PlanningDtos.PlanStop(s.getSeq(), s.getKind().name(), s.getCompany(), s.getPlace(),
                s.getWindowFrom(), s.getWindowTo(), s.getEta(), s.getPallets(), s.getForDate(), s.getLat(), s.getLng(),
                stopShipments(s, byId));
    }

    public List<StopShipment> stopShipments(TripStopEn s, Map<String, ShipmentEn> byId) {
        return json.strings(s.getShipmentIds()).stream()
                .map(byId::get)
                .filter(java.util.Objects::nonNull)
                .map(sh -> new StopShipment(sh.getOrderNumber() != null ? sh.getOrderNumber() : sh.getNumber(),
                        sh.getNumber()))
                .toList();
    }

    /**
     * Load plan from the cab (LIFO): pallets of the last delivery stop go in first, the first delivery last (at the
     * door). A pallet is {@code wrongOrder} when it is loaded before a pallet of a later stop.
     */
    public List<PlanPallet> slots(List<TripStopEn> ordered, int capacity) {
        PlanPallet[] slots = new PlanPallet[capacity];
        List<TripStopEn> deliveries = ordered.stream()
                .filter(s -> s.getKind() == StopKind.DELIVERY)
                .sorted(Comparator.comparingInt(TripStopEn::getSeq).reversed())
                .toList();
        int i = 0;
        for (TripStopEn d : deliveries) {
            for (int p = 0; p < d.getPallets() && i < capacity; p++) {
                slots[i++] = new PlanPallet(d.getSeq(), null);
            }
        }
        return new ArrayList<>(Arrays.asList(slots));
    }

    /** Share of the trip cost per order, proportional to C_solo (vault 21 §8). */
    public List<PlanningDtos.TripCostShare> costShares(List<TripStopEn> ordered, Map<String, ShipmentEn> byId) {
        Map<String, BigDecimal> byOrder = new LinkedHashMap<>();
        ordered.stream().filter(s -> s.getKind() == StopKind.DELIVERY)
                .flatMap(s -> json.strings(s.getShipmentIds()).stream())
                .map(byId::get).filter(java.util.Objects::nonNull).distinct()
                .forEach(sh -> byOrder.merge(sh.getOrderNumber() != null ? sh.getOrderNumber() : sh.getNumber(),
                        sh.getSoloCost() == null ? BigDecimal.ONE : sh.getSoloCost(), BigDecimal::add));
        BigDecimal total = byOrder.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        List<PlanningDtos.TripCostShare> result = new ArrayList<>();
        byOrder.forEach((order, solo) -> result.add(new PlanningDtos.TripCostShare(order,
                total.signum() == 0 ? 0 : Math.round(solo.doubleValue() / total.doubleValue() * 1000) / 1000.0)));
        return result;
    }

    public PlanningDtos.Trip trip(TripEn t) {
        List<TripStopEn> list = stops.findByTripIdOrderBySeq(t.getId());
        return trip(t, list, shipmentsOf(list));
    }

    public List<PlanningDtos.Trip> trips(List<TripEn> list) {
        Map<UUID, List<TripStopEn>> stopsByTrip = stopsOf(list);
        Map<String, ShipmentEn> byId = shipmentsOf(stopsByTrip.values().stream().flatMap(List::stream).toList());
        return list.stream().map(t -> trip(t, stopsByTrip.getOrDefault(t.getId(), List.of()), byId)).toList();
    }

    public PlanningDtos.Trip trip(TripEn t, List<TripStopEn> tripStops, Map<String, ShipmentEn> byId) {
        VehicleTypeEn type = types.findById(t.getVehicleTypeCode()).orElseThrow();
        String seal = tripStops.stream().filter(s -> s.getSealNumber() != null).map(TripStopEn::getSealNumber)
                .findFirst().orElse(t.getPlannedSeal());
        boolean sealOk = tripStops.stream().noneMatch(s -> "mismatch".equals(s.getSealCheck()));
        List<PlanningDtos.TripStop> view = tripStops.stream().sorted(Comparator.comparingInt(TripStopEn::getSeq))
                .map(s -> new PlanningDtos.TripStop(s.getSeq(), s.getKind().name(), s.getCompany(), s.getPlace(),
                        s.getWindowFrom(), s.getWindowTo(), s.getEta(), s.getPallets(), s.getForDate(), s.getLat(),
                        s.getLng(), stopShipments(s, byId),
                        s.getStatus() == StopStatus.SKIPPED ? StopStatus.PENDING.name() : s.getStatus().name(),
                        s.getActual(), pod(s, seal, sealOk), failureReason(s)))
                .toList();
        PlanningDtos.Position position = null;
        if (t.getStatus() == TripStatus.IN_PROGRESS && t.getVehicleId() != null) {
            VehicleEn v = vehicles.findById(t.getVehicleId()).orElse(null);
            if (v != null && v.getLastLat() != null) {
                position = new PlanningDtos.Position(v.getLastLat(), v.getLastLng());
            }
        }
        return new PlanningDtos.Trip(t.getNumber(), t.getTripDate().toString(), t.getPlate(), type.getPlanClass(),
                t.getVehicleDescription(), t.getDriverName(), t.getDepotCode(), t.getStatus().name(),
                t.getRunId() == null ? null : String.valueOf(t.getRunId()), round1(t.getPlannedKm()),
                t.getActualKm() == null ? null : round1(t.getActualKm()), t.getPlannedDurationMin(),
                t.getActualDurationMin(), view, position, t.getCrewMode().name(), t.getRestMinutes(),
                money(t.getCrewExtraCost()), driverInactive(t));
    }

    private DriverRepository driverRepo;

    /** Setter-injected so that the constructor signature recorded in the freeze store stays unchanged. */
    @Autowired
    void setDriverRepo(DriverRepository driverRepo) {
        this.driverRepo = driverRepo;
    }

    /** WS-6 §5.7: an upcoming trip whose driver was deactivated stays assigned but is flagged for reassignment. */
    private Boolean driverInactive(TripEn t) {
        if (driverRepo == null || t.getDriverId() == null || !(t.getStatus() == TripStatus.DRAFT
                || t.getStatus() == TripStatus.APPROVED || t.getStatus() == TripStatus.IN_PROGRESS)) {
            return null;
        }
        return driverRepo.findById(t.getDriverId()).filter(d -> d.getStatus() == DriverStatus.INACTIVE)
                .map(d -> Boolean.TRUE).orElse(null);
    }

    private PlanningDtos.TripProofOfDelivery pod(TripStopEn s, String seal, boolean sealOk) {
        if (s.getPod() == null) {
            return null;
        }
        var node = json.tree(s.getPod());
        List<String> shortages = new ArrayList<>();
        json.tree(s.getDamages()).forEach(d -> shortages.add(d.path("label").asString("") + " · "
                + d.path("kind").asString("") + " ×" + d.path("quantity").asInt(1)));
        return new PlanningDtos.TripProofOfDelivery(node.path("signerName").asString(""),
                node.path("signedAt").asString(""), seal == null ? "" : seal, sealOk,
                shortages.isEmpty() ? null : String.join("; ", shortages), node.path("photos").asInt(0));
    }

    private String failureReason(TripStopEn s) {
        if (s.getFailure() == null) {
            return null;
        }
        var node = json.tree(s.getFailure());
        String reason = switch (node.path("reason").asString("")) {
            case "NO_RECIPIENT" -> "Brak odbiorcy";
            case "REFUSED" -> "Odmowa przyjęcia";
            case "WRONG_ADDRESS" -> "Błędny adres";
            default -> node.path("reason").asString("");
        };
        String comment = node.path("comment").asString("");
        return comment.isBlank() ? reason : reason + " — " + comment;
    }

    public Map<UUID, List<TripStopEn>> stopsOf(List<TripEn> list) {
        Map<UUID, List<TripStopEn>> result = new LinkedHashMap<>();
        if (list.isEmpty()) {
            return result;
        }
        stops.findByTripIdInOrderBySeq(list.stream().map(TripEn::getId).toList())
                .forEach(s -> result.computeIfAbsent(s.getTripId(), k -> new ArrayList<>()).add(s));
        return result;
    }

    public Map<String, ShipmentEn> shipmentsOf(List<TripStopEn> list) {
        List<UUID> ids = list.stream().flatMap(s -> json.uuids(s.getShipmentIds()).stream()).distinct().toList();
        Map<String, ShipmentEn> map = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            shipments.findByIdIn(ids).forEach(s -> map.put(s.getId().toString(), s));
        }
        return map;
    }

    static double money(BigDecimal value) {
        return value == null ? 0 : value.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue();
    }

    static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    public static String iso(Instant i) {
        return i == null ? null : i.toString();
    }

    public static String hhmm(Instant i) {
        return TimeSupport.hhmm(i);
    }
}
