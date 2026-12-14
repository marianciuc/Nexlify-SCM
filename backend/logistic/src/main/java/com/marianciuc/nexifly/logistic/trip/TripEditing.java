package com.marianciuc.nexifly.logistic.trip;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.marianciuc.nexifly.logistic.carrier.FleetAudit;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DockSlotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos.ConstraintViolation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Stop list edits: removing a shipment from a trip and re-timing a sequence (ETA, km, cost, time windows). */
@Component
public class TripEditing {

    private final TripRepository trips;
    private final TripStopRepository stops;
    private final ShipmentRepository shipments;
    private final DockSlotRepository dockSlots;
    private final DepotRepository depots;
    private final VehicleTypeRepository types;
    private final RoutingService routing;
    private final Json json;

    public TripEditing(TripRepository trips, TripStopRepository stops, ShipmentRepository shipments,
                       DockSlotRepository dockSlots, DepotRepository depots, VehicleTypeRepository types,
                       RoutingService routing, Json json) {
        this.trips = trips;
        this.stops = stops;
        this.shipments = shipments;
        this.dockSlots = dockSlots;
        this.depots = depots;
        this.types = types;
        this.routing = routing;
        this.json = json;
    }

    private FleetAudit audit;

    /** Setter-injected: the constructor signature is recorded in the T-ARCH-01 freeze store. */
    @Autowired
    void setAudit(FleetAudit audit) {
        this.audit = audit;
    }

    /** Takes a shipment off a trip; empty stops disappear (not started) or become SKIPPED (started). */
    public void detachShipment(UUID tripId, UUID shipmentId) {
        TripEn trip = trips.findById(tripId).orElse(null);
        if (trip == null) {
            return;
        }
        ShipmentEn shipment = shipments.findById(shipmentId).orElse(null);
        boolean started = trip.getStatus() == TripStatus.IN_PROGRESS || trip.getStatus() == TripStatus.COMPLETED;
        List<TripStopEn> list = stops.findByTripIdOrderBySeq(tripId);
        List<TripStopEn> keep = new ArrayList<>();
        for (TripStopEn stop : list) {
            List<String> ids = json.strings(stop.getShipmentIds());
            if (ids.remove(shipmentId.toString())) {
                stop.setShipmentIds(json.write(ids));
                if (shipment != null) {
                    stop.setPallets(Math.max(0, stop.getPallets() - shipment.getHuCount()));
                    stop.setWeightKg(Math.max(0, stop.getWeightKg() - shipment.getWeightKg()));
                }
                if (ids.isEmpty()) {
                    if (started) {
                        stop.setStatus(StopStatus.SKIPPED);
                    } else {
                        dockSlots.findByTripId(tripId).stream()
                                .filter(d -> stop.getId().equals(d.getStopId()))
                                .forEach(dockSlots::delete);
                        stops.delete(stop);
                        continue;
                    }
                }
            }
            keep.add(stop);
        }
        if (!started) {
            stops.flush();
            for (int i = 0; i < keep.size(); i++) {
                keep.get(i).setSeq(i + 1);
            }
            if (keep.stream().noneMatch(s -> s.getKind() == StopKind.DELIVERY)
                    && TripEn.canTransition(trip.getStatus(), TripStatus.CANCELLED)) {
                TripStatus was = trip.getStatus();
                trip.setStatus(TripStatus.CANCELLED);
                // The last shipment left: the trip cancels itself (system action, the carrier comes from the trip row).
                Map<String, Object> after = new java.util.LinkedHashMap<>();
                after.put("status", TripStatus.CANCELLED.name());
                after.put("previousStatus", was.name());
                after.put("reason", "NO_SHIPMENTS_LEFT");
                audit.recordSystem(trip.getCarrierCompanyId(), "TRIP_CANCELLED", "TRIP", trip.getNumber(),
                        trip.getNumber(), after);
            } else {
                retime(trip, keep, false);
            }
        }
    }

    /**
     * Recomputes leg distances, ETAs, km, duration and cost for {@code ordered}. With {@code strict} returns the
     * first violated window (or pickup-after-delivery) instead of applying the result.
     */
    public Optional<ConstraintViolation> retime(TripEn trip, List<TripStopEn> ordered, boolean strict) {
        VehicleTypeEn type = types.findById(trip.getVehicleTypeCode()).orElseThrow();
        DepotEn depot = depots.findByCarrierCompanyIdAndCode(trip.getCarrierCompanyId(), trip.getDepotCode())
                .orElse(null);
        List<GeoPoint> points = new ArrayList<>();
        points.add(depot != null ? new GeoPoint(depot.getLat(), depot.getLng())
                : new GeoPoint(ordered.get(0).getLat(), ordered.get(0).getLng()));
        ordered.forEach(s -> points.add(new GeoPoint(s.getLat(), s.getLng())));
        DistanceMatrix m = routing.matrix(type.getProfile(), points);

        // A shipment must be picked up before it is delivered.
        Map<String, Integer> pickupIndex = new java.util.HashMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            TripStopEn s = ordered.get(i);
            for (String id : json.strings(s.getShipmentIds())) {
                if (s.getKind() == StopKind.PICKUP) {
                    pickupIndex.put(id, i);
                } else if (strict && pickupIndex.getOrDefault(id, Integer.MAX_VALUE) > i) {
                    TripStopEn pickup = ordered.stream().filter(p -> p.getKind() == StopKind.PICKUP
                            && json.strings(p.getShipmentIds()).contains(id)).findFirst().orElse(s);
                    return Optional.of(new ConstraintViolation(i + 1, s.getCompany(), pickup.getCompany(),
                            s.getCompany(), s.getEta(), s.getWindowFrom(), s.getWindowTo(), 0));
                }
            }
        }

        int clock = TimeSupport.minutes(trip.getStartTime());
        int start = clock;
        int idleStart = 0;
        double km = 0;
        List<String> etas = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) {
            TripStopEn s = ordered.get(i);
            double legKm = m.km(i, i + 1);
            int legMin = (int) Math.round(m.minutes(i, i + 1));
            int arrival = clock + legMin;
            int begin = Math.max(arrival, TimeSupport.minutes(s.getWindowFrom()));
            if (i == 0) {
                // Waiting for the first window is not paid: the vehicle leaves the depot that much later.
                idleStart = begin - arrival;
            }
            int late = begin - TimeSupport.minutes(s.getWindowTo());
            if (strict && late > 0) {
                return Optional.of(new ConstraintViolation(i + 1, s.getCompany(), null, s.getCompany(),
                        TimeSupport.hhmmOfMinutes(begin), s.getWindowFrom(), s.getWindowTo(), late));
            }
            etas.add(TimeSupport.hhmmOfMinutes(begin));
            int service = s.getKind() == StopKind.PICKUP ? 15 + 2 * s.getPallets() : 10 + 2 * s.getPallets();
            clock = begin + service;
            km += legKm;
            s.setLegKm(round1(legKm));
            s.setLegMinutes(legMin);
        }
        km += m.km(ordered.size(), 0);
        clock += (int) Math.round(m.minutes(ordered.size(), 0));
        for (int i = 0; i < ordered.size(); i++) {
            ordered.get(i).setEta(etas.get(i));
        }
        start += idleStart;
        trip.setStartTime(TimeSupport.hhmmOfMinutes(start));
        trip.setPlannedKm(round1(km));
        trip.setPlannedDurationMin(clock - start);
        // Crew extras of an overnight / double-crew trip stay part of its cost (same basis as the planning run).
        BigDecimal crewExtra = trip.getCrewExtraCost() == null ? BigDecimal.ZERO : trip.getCrewExtraCost();
        trip.setPlannedCost(TariffCalculator.cost(type, km, clock - start).add(crewExtra));
        return Optional.empty();
    }

    /** Shipments referenced by the stops, by id. */
    public Map<String, ShipmentEn> shipmentsOf(List<TripStopEn> list) {
        List<UUID> ids = list.stream().flatMap(s -> json.uuids(s.getShipmentIds()).stream()).distinct().toList();
        return shipments.findByIdIn(ids).stream()
                .collect(Collectors.toMap(s -> s.getId().toString(), Function.identity()));
    }

    public static List<TripStopEn> sorted(List<TripStopEn> list) {
        return list.stream().sorted(Comparator.comparingInt(TripStopEn::getSeq)).toList();
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
