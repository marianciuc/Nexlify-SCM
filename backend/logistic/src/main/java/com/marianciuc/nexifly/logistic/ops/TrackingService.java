package com.marianciuc.nexifly.logistic.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.access.ShipmentAccess;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.web.dto.TrackingDtos;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Order tracking (DRW-101, vault 10 §8): only the order parties, the carrier of the shipment and the moderator see it, and only the own pickup and
 * delivery stops plus the vehicle position — other customers' stops on the trip are never disclosed (T-LOG-05).
 */
@Service
public class TrackingService {

    private final ShipmentRepository shipments;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final VehicleRepository vehicles;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;

    public TrackingService(ShipmentRepository shipments, TripRepository trips, TripStopRepository stops,
                           VehicleRepository vehicles, LogisticsProperties props, Json json, Clock clock) {
        this.shipments = shipments;
        this.trips = trips;
        this.stops = stops;
        this.vehicles = vehicles;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public TrackingDtos.ShipmentTracking tracking(UUID orderId) {
        TenantContext.requireCompanyId();
        CurrentUser user = TenantContext.require();
        ShipmentEn s = shipments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(x -> ShipmentAccess.party(user, x) || ShipmentAccess.carrier(user, x)
                        || ShipmentAccess.moderator(user, x))
                .filter(x -> x.getStatus() != ShipmentStatus.CANCELLED)
                .max(Comparator.comparing(ShipmentEn::getCreatedAt))
                .orElseThrow(() -> LogisticsErrors.notFound("Shipment"));
        TripEn trip = s.getTripId() == null ? null : trips.findById(s.getTripId()).orElse(null);
        List<TripStopEn> tripStops = trip == null ? List.of() : stops.findByTripIdOrderBySeq(trip.getId());
        TripStopEn pickup = own(tripStops, s, StopKind.PICKUP);
        TripStopEn delivery = own(tripStops, s, StopKind.DELIVERY);
        Instant now = clock.instant();

        Instant eta = s.getDeliveryEta() != null ? s.getDeliveryEta() : s.getWindowFrom();
        int delay = 0;
        if (trip != null && trip.getStatus() == TripStatus.IN_PROGRESS && delivery != null && delivery.isOpen()) {
            TripStopEn next = tripStops.stream().filter(TripStopEn::isOpen).findFirst().orElse(delivery);
            Instant plannedNext = TimeSupport.at(trip.getTripDate(), next.getEta());
            delay = (int) Math.max(0, Duration.between(plannedNext, now).toMinutes());
            eta = eta.plus(Duration.ofMinutes(delay));
        }
        if (delivery != null && delivery.getCompletedAt() != null) {
            eta = delivery.getCompletedAt();
        }
        TrackingDtos.Delay delayInfo = null;
        if (eta.isAfter(s.getWindowTo())) {
            long width = Duration.between(s.getWindowFrom(), s.getWindowTo()).toMinutes();
            delayInfo = new TrackingDtos.Delay(eta.toString(), eta.plus(Duration.ofMinutes(Math.min(60, width))).toString(),
                    s.getWindowFrom().toString(), s.getWindowTo().toString(), "ruch drogowy");
        }

        TrackingDtos.LatLng from = new TrackingDtos.LatLng(s.getPickupLat(), s.getPickupLng());
        TrackingDtos.LatLng to = new TrackingDtos.LatLng(s.getDropoffLat(), s.getDropoffLng());
        TrackingDtos.LatLng position = from;
        // A partner's vehicle (plate, GPS) is shown to the partner itself only, never to the buyer or the moderator.
        boolean vehicleVisible = ShipmentAccess.carrier(user, s)
                || CarrierScope.ofCarrier(s.getCarrierCompanyId(), props).isPlatform();
        if (vehicleVisible && trip != null && trip.getVehicleId() != null) {
            VehicleEn v = vehicles.findById(trip.getVehicleId()).orElse(null);
            if (v != null && v.getLastLat() != null && trip.getStatus() == TripStatus.IN_PROGRESS) {
                position = new TrackingDtos.LatLng(v.getLastLat(), v.getLastLng());
            }
        }
        if (s.getStatus() == ShipmentStatus.DELIVERED) {
            position = to;
        }
        List<TrackingDtos.LatLng> path = new ArrayList<>(List.of(from));
        if (!position.equals(from) && !position.equals(to)) {
            path.add(position);
        }
        path.add(to);

        boolean pickedUp = s.getPickedUpAt() != null;
        boolean delivered = s.getStatus() == ShipmentStatus.DELIVERED;
        List<TrackingDtos.TrackingStop> view = List.of(
                new TrackingDtos.TrackingStop("pickup", pickup != null && pickup.getPlace() != null
                        ? s.getSenderName() + " · " + pickup.getPlace() : s.getSenderName(), "pickup",
                        (pickedUp ? s.getPickedUpAt() : s.getPickupEta() != null ? s.getPickupEta() : s.getWindowFrom()).toString(),
                        null, pickedUp, from.lat(), from.lng()),
                new TrackingDtos.TrackingStop("destination", s.getDropoffCity().isBlank() ? s.getReceiverName()
                        : s.getReceiverName() + " · " + s.getDropoffCity(), "destination", eta.toString(),
                        delay > 0 ? delay : null, delivered || (delivery != null && delivery.getStatus() == StopStatus.DELIVERED),
                        to.lat(), to.lng()));
        return new TrackingDtos.ShipmentTracking(s.getNumber(), trip == null ? "" : trip.getNumber(),
                trip == null || !vehicleVisible ? "" : trip.getPlate(), eta.toString(),
                new TrackingDtos.Window(s.getWindowFrom().toString(), s.getWindowTo().toString()), delayInfo, false,
                path, position, view);
    }

    private TripStopEn own(List<TripStopEn> list, ShipmentEn s, StopKind kind) {
        return list.stream().filter(t -> t.getKind() == kind && json.strings(t.getShipmentIds()).contains(s.getId().toString()))
                .findFirst().orElse(null);
    }
}
