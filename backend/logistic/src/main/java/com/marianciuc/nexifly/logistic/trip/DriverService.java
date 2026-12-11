package com.marianciuc.nexifly.logistic.trip;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.Sscc;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DriverActionEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DriverStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.VehicleStatus;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DriverActionRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.ops.DocumentService;
import com.marianciuc.nexifly.logistic.planning.PlanningViews;
import com.marianciuc.nexifly.logistic.pod.PodPhotoStore;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverEvent;
import com.marianciuc.nexifly.logistic.web.dto.DriverDtos.DriverScanResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

/**
 * Driver app (SCR-501…508, vault 10 §4.3–4.4, WP-13): the trip of the day and event-style actions replayed from the
 * offline queue (deduplicated by the client action id). Only the assigned driver sees the trip (others → 404).
 */
@Service
public class DriverService {

    private static final EnumSet<TripStatus> DRIVER_VISIBLE = EnumSet.of(TripStatus.APPROVED, TripStatus.IN_PROGRESS,
            TripStatus.COMPLETED);
    private static final TypeReference<List<Map<String, Object>>> MAPS = new TypeReference<>() {
    };

    private final DriverRepository drivers;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final ShipmentRepository shipments;
    private final HandlingUnitRepository units;
    private final VehicleRepository vehicles;
    private final VehicleTypeRepository types;
    private final TransportDocumentRepository documentRepo;
    private final DriverActionRepository actions;
    private final DocumentService documents;
    private final LogisticsEventPublisher events;
    private final PlanningViews views;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;

    public DriverService(DriverRepository drivers, TripRepository trips, TripStopRepository stops,
                         ShipmentRepository shipments, HandlingUnitRepository units, VehicleRepository vehicles,
                         VehicleTypeRepository types, TransportDocumentRepository documentRepo,
                         DriverActionRepository actions, DocumentService documents, LogisticsEventPublisher events,
                         PlanningViews views, LogisticsProperties props, Json json, Clock clock) {
        this.drivers = drivers;
        this.trips = trips;
        this.stops = stops;
        this.shipments = shipments;
        this.units = units;
        this.vehicles = vehicles;
        this.types = types;
        this.documentRepo = documentRepo;
        this.actions = actions;
        this.documents = documents;
        this.events = events;
        this.views = views;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    private PodPhotoStore podPhotos;

    /**
     * PoD photo store (photos uploaded before the DELIVERED event count into the PoD summary). Setter-injected so that
     * the constructor signature recorded in the T-ARCH-01 freeze store stays unchanged.
     */
    @Autowired
    void setPodPhotos(PodPhotoStore podPhotos) {
        this.podPhotos = podPhotos;
    }

    // ------------------------------------------------------------------------------------------- identity

    /** The DRIVER profile of the caller: by user id, else bound on first use by the gateway e-mail within the caller's carrier. */
    @Transactional
    public DriverEn currentDriver(CarrierScope scope, String email) {
        UUID userId = TenantContext.require().userId();
        Optional<DriverEn> byUser = drivers.findByUserId(userId);
        if (byUser.isPresent() && scope.owns(byUser.get().getCarrierCompanyId())) {
            return byUser.get();
        }
        if (byUser.isEmpty() && email != null && !email.isBlank()) {
            Optional<DriverEn> byEmail = drivers.findByCarrierCompanyIdAndEmailIgnoreCase(
                    scope.carrierId(), email.trim());
            if (byEmail.isPresent() && byEmail.get().getUserId() == null) {
                DriverEn d = byEmail.get();
                d.setUserId(userId);
                d.setStatus(DriverStatus.ACTIVE);
                return d;
            }
        }
        throw new DomainException("DRIVER_NOT_FOUND", HttpStatus.NOT_FOUND, "No driver profile for this account");
    }

    private Optional<TripEn> tripOfDay(DriverEn driver) {
        LocalDate today = TimeSupport.today(clock);
        List<TripEn> list = trips.findByDriverIdAndTripDateAndStatusInOrderByStartTime(driver.getId(), today, DRIVER_VISIBLE);
        return list.stream().filter(t -> t.getStatus() == TripStatus.IN_PROGRESS).findFirst()
                .or(() -> list.stream().filter(t -> t.getStatus() == TripStatus.APPROVED).findFirst())
                .or(() -> list.stream().findFirst());
    }

    private TripEn ownTrip(DriverEn driver, String tripRef) {
        if (tripRef == null || tripRef.isBlank()) {
            return tripOfDay(driver).orElseThrow(() -> LogisticsErrors.notFound("Trip"));
        }
        Optional<TripEn> trip = trips.findByCarrierCompanyIdAndNumber(driver.getCarrierCompanyId(), tripRef);
        if (trip.isEmpty()) {
            try {
                trip = trips.findById(UUID.fromString(tripRef));
            } catch (IllegalArgumentException ignored) {
                // not a UUID
            }
        }
        return trip.filter(t -> visibleTo(driver, t)).orElseThrow(() -> LogisticsErrors.notFound("Trip"));
    }

    private static boolean visibleTo(DriverEn driver, TripEn t) {
        return driver.getId().equals(t.getDriverId())
                && driver.getCarrierCompanyId().equals(t.getCarrierCompanyId()) && DRIVER_VISIBLE.contains(t.getStatus());
    }

    // ------------------------------------------------------------------------------------------- queries

    @Transactional
    public DriverDtos.DriverTrip today(CarrierScope scope, String email) {
        DriverEn driver = currentDriver(scope, email);
        return tripOfDay(driver).map(this::view).orElse(null);
    }

    // ------------------------------------------------------------------------------------------- events

    @Transactional
    public DriverDtos.DriverEventResult handle(CarrierScope scope, String email, String tripRef, DriverEvent event) {
        DriverEn driver = currentDriver(scope, email);
        TripEn trip = tripOf(driver, tripRef != null ? tripRef : event.tripId(), event.id());
        String actionId = actionId(trip, event.id());
        Optional<DriverActionEn> done = actions.findById(actionId);
        if (done.isPresent()) {
            DriverScanResult scan = json.read(done.get().getResult(), DriverScanResult.class);
            return new DriverDtos.DriverEventResult(view(trip), scan);
        }
        JsonNode p = json.mapper().valueToTree(event.payload() == null ? Map.of() : event.payload());
        Instant now = clock.instant();
        DriverScanResult scan = switch (event.type()) {
            case "TRIP_STARTED" -> startTrip(trip, p, now);
            case "STOP_ARRIVED" -> arrive(trip, stop(trip, p), now);
            case "HU_SCANNED" -> scanHu(trip, stop(trip, p), p.path("sscc").asString(""));
            case "SEAL_RECORDED" -> seal(trip, stop(trip, p), p, now);
            case "PICKUP_PARTIAL" -> partial(trip, stop(trip, p), p);
            case "PICKUP_FINISHED" -> finishPickup(trip, stop(trip, p), now);
            case "SEAL_CHECKED" -> sealCheck(trip, stop(trip, p), "ok", p);
            case "SEAL_MISMATCH" -> sealCheck(trip, stop(trip, p), "mismatch", p);
            case "DELIVERY_FAILED" -> failDelivery(trip, stop(trip, p), p, now);
            case "POD_DAMAGE_ADDED" -> addDamage(trip, stop(trip, p), p);
            case "DELIVERED" -> deliver(trip, stop(trip, p), p, now);
            case "TRIP_FINISHED" -> finishTrip(trip, p, now);
            default -> throw LogisticsErrors.unprocessable("DRIVER_EVENT_UNKNOWN", event.type());
        };
        DriverActionEn action = new DriverActionEn();
        action.setActionId(actionId);
        action.setTripId(trip.getId());
        action.setType(event.type());
        action.setResult(scan == null ? null : json.write(scan));
        action.setReceivedAt(now);
        actions.save(action);
        stops.flush();
        return new DriverDtos.DriverEventResult(view(trip), scan);
    }

    /** The trip of an event; without a reference a replay stays on the driver's trip that first took the event. */
    private TripEn tripOf(DriverEn driver, String tripRef, String eventId) {
        if (tripRef == null || tripRef.isBlank()) {
            Optional<TripEn> first = actions.findById(eventId).flatMap(a -> trips.findById(a.getTripId()))
                    .filter(t -> visibleTo(driver, t));
            if (first.isPresent()) {
                return first.get();
            }
        }
        return ownTrip(driver, tripRef);
    }

    /**
     * Key of the event in the action log: the client's id, or an id derived from the trip when another trip already took
     * it. Client ids are unique per device queue only, so another trip's row must not answer (or swallow) this event.
     */
    private String actionId(TripEn trip, String eventId) {
        String id = eventId;
        for (Optional<DriverActionEn> row = actions.findById(id);
                row.isPresent() && !trip.getId().equals(row.get().getTripId()); row = actions.findById(id)) {
            id = UUID.nameUUIDFromBytes((trip.getId() + ":" + id).getBytes(StandardCharsets.UTF_8)).toString();
        }
        return id;
    }

    private TripStopEn stop(TripEn trip, JsonNode p) {
        String stopId = p.path("stopId").asString("");
        return stops.findByTripIdOrderBySeq(trip.getId()).stream()
                .filter(s -> s.getId().toString().equals(stopId))
                .findFirst().orElseThrow(() -> LogisticsErrors.notFound("Stop"));
    }

    private void requireStarted(TripEn trip) {
        if (trip.getStatus() != TripStatus.IN_PROGRESS) {
            throw LogisticsErrors.conflict("TRIP_NOT_STARTED", trip.getNumber());
        }
    }

    private DriverScanResult startTrip(TripEn trip, JsonNode p, Instant now) {
        if (trip.getStatus() == TripStatus.IN_PROGRESS) {
            return null;
        }
        trip.transitionTo(TripStatus.IN_PROGRESS);
        trip.setStartedAt(now);
        trip.setStartOdometer(p.path("odometer").isNumber() ? p.path("odometer").asInt() : null);
        vehicles.findById(trip.getVehicleId()).ifPresent(v -> {
            v.setStatus(VehicleStatus.ON_ROUTE);
            if (trip.getStartOdometer() != null) {
                v.setOdometerKm(trip.getStartOdometer());
            }
        });
        documents.setStatus(trip.getId(), DocumentKind.LOAD_PLAN, DocumentStatus.DONE);
        return null;
    }

    private DriverScanResult arrive(TripEn trip, TripStopEn stop, Instant now) {
        requireStarted(trip);
        if (stop.getArrivedAt() == null) {
            stop.setArrivedAt(now);
        }
        return null;
    }

    /** HU_LOCKED (units of this trip only) / own unit (ok, HU_DUPLICATE) / unit of another stop of the same kind (HU_WRONG_STOP) / HU_UNKNOWN. */
    DriverScanResult scanHu(TripEn trip, TripStopEn stop, String code) {
        requireStarted(trip);
        String normalized = Sscc.normalize(code);
        List<TripStopEn> all = stops.findByTripIdOrderBySeq(trip.getId());
        List<DriverDtos.DriverHandlingUnit> own = unitsOf(stop, all);
        // A unit that is not on this trip answers like an unknown code, whatever its state.
        Optional<HandlingUnitEn> hu = units.findBySscc(code).or(() -> units.findBySscc("00" + normalized))
                .filter(u -> all.stream().anyMatch(s -> json.uuids(s.getShipmentIds()).contains(u.getShipmentId())));
        if (hu.isPresent() && hu.get().isLocked()) {
            return new DriverScanResult(false, null, "HU_LOCKED", code, null);
        }
        Optional<DriverDtos.DriverHandlingUnit> mine = own.stream()
                .filter(u -> Sscc.normalize(u.sscc()).equals(normalized)).findFirst();
        if (mine.isPresent()) {
            if (mine.get().scanned()) {
                return new DriverScanResult(false, null, "HU_DUPLICATE", code, null);
            }
            List<String> scanned = json.strings(stop.getScanned());
            scanned.add(normalized);
            stop.setScanned(json.write(scanned));
            DriverDtos.DriverHandlingUnit u = mine.get();
            return new DriverScanResult(true, new DriverDtos.DriverHandlingUnit(u.sscc(), u.label(), u.weightKg(),
                    u.forStop(), true, u.locked()), null, null, null);
        }
        for (TripStopEn other : all) {
            if (!other.getId().equals(stop.getId()) && other.getKind() == stop.getKind()
                    && unitsOf(other, all).stream().anyMatch(u -> Sscc.normalize(u.sscc()).equals(normalized))) {
                return new DriverScanResult(false, null, "HU_WRONG_STOP", code, other.getSeq());
            }
        }
        List<String> foreign = json.strings(stop.getForeignScans());
        if (!foreign.contains(code)) {
            foreign.add(code);
            stop.setForeignScans(json.write(foreign));
        }
        return new DriverScanResult(false, null, "HU_UNKNOWN", code, null);
    }

    private DriverScanResult seal(TripEn trip, TripStopEn stop, JsonNode p, Instant now) {
        requireStarted(trip);
        stop.setSealNumber(p.path("number").asString("").trim());
        stop.setSealPhotos(p.path("photos").asInt(0));
        stop.setSealRecordedAt(now);
        return null;
    }

    private DriverScanResult partial(TripEn trip, TripStopEn stop, JsonNode p) {
        requireStarted(trip);
        List<String> missing = unitsOf(stop, stops.findByTripIdOrderBySeq(trip.getId())).stream()
                .filter(u -> !u.scanned()).map(DriverDtos.DriverHandlingUnit::sscc).toList();
        stop.setPartialPickup(json.write(new DriverDtos.PartialPickup(p.path("reason").asString("NOT_READY"),
                p.path("comment").asString(""), missing)));
        return null;
    }

    /** SCR-502.05: seal mandatory on TRUCK/SEMI; missing units need a partial pickup first. */
    private DriverScanResult finishPickup(TripEn trip, TripStopEn stop, Instant now) {
        requireStarted(trip);
        if (stop.getStatus() != StopStatus.PENDING) {
            return null;
        }
        VehicleTypeEn type = types.findById(trip.getVehicleTypeCode()).orElseThrow();
        if (type.isSealRequired() && (stop.getSealNumber() == null || stop.getSealNumber().isBlank())) {
            throw LogisticsErrors.unprocessable("SEAL_REQUIRED", "Seal number required for " + type.getPlanClass());
        }
        List<String> missing = unitsOf(stop, stops.findByTripIdOrderBySeq(trip.getId())).stream()
                .filter(u -> !u.scanned()).map(DriverDtos.DriverHandlingUnit::sscc).toList();
        if (!missing.isEmpty() && stop.getPartialPickup() == null) {
            throw LogisticsErrors.unprocessable("HU_MISSING", json.write(Map.of("count", missing.size())));
        }
        if (stop.getArrivedAt() == null) {
            stop.setArrivedAt(now);
        }
        stop.setStatus(StopStatus.PICKED_UP);
        stop.setActual(TimeSupport.hhmm(now));
        stop.setCompletedAt(now);
        for (ShipmentEn s : shipments.findByIdIn(json.uuids(stop.getShipmentIds()))) {
            if (s.getStatus() != ShipmentStatus.PLANNED) {
                continue;
            }
            s.transitionTo(ShipmentStatus.PICKED_UP, now);
            s.setPickedUpAt(now);
            List<String> handlingUnits = units.findByShipmentIdOrderBySeq(s.getId()).stream().map(HandlingUnitEn::getSscc).toList();
            List<String> missingHu = handlingUnits.stream().filter(h -> missing.stream()
                    .anyMatch(m -> Sscc.normalize(m).equals(Sscc.normalize(h)))).toList();
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("tripId", trip.getId());
            extra.put("tripNumber", trip.getNumber());
            extra.put("pickedUpAt", now);
            extra.put("handlingUnits", handlingUnits);
            extra.put("sealNumber", stop.getSealNumber());
            extra.put("partial", !missingHu.isEmpty());
            extra.put("missingHu", missingHu);
            events.shipmentEvent("ShipmentPickedUp", s, extra);
            documents.issue(trip, DocumentKind.WZ, stop, s.getId(), DocumentStatus.APPROVED);
        }
        return null;
    }

    private DriverScanResult sealCheck(TripEn trip, TripStopEn stop, String result, JsonNode p) {
        requireStarted(trip);
        stop.setSealCheck(result);
        if ("mismatch".equals(result)) {
            for (ShipmentEn s : shipments.findByIdIn(json.uuids(stop.getShipmentIds()))) {
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("tripId", trip.getId());
                extra.put("tripNumber", trip.getNumber());
                extra.put("expectedSeal", trip.getPlannedSeal());
                extra.put("foundSeal", p.path("number").asString(""));
                extra.put("comment", p.path("comment").asString(""));
                extra.put("photos", p.path("photos").asInt(0));
                events.shipmentEvent("SealMismatchDetected", s, extra);
            }
        }
        return null;
    }

    /** Failed stop (vault 10 §4.4): attempts++, willRetry = attempts < 2 → back to the pool of the next workday. */
    private DriverScanResult failDelivery(TripEn trip, TripStopEn stop, JsonNode p, Instant now) {
        requireStarted(trip);
        if (stop.getStatus() != StopStatus.PENDING) {
            return null;
        }
        stop.setStatus(StopStatus.DELIVERY_FAILED);
        stop.setCompletedAt(now);
        stop.setActual(TimeSupport.hhmm(now));
        String reason = p.path("reason").asString("OTHER");
        stop.setFailure(json.write(new DriverDtos.StopFailure(reason, p.path("comment").asString(""),
                p.path("photos").asInt(0))));
        for (ShipmentEn s : shipments.findByIdIn(json.uuids(stop.getShipmentIds()))) {
            if (!ShipmentEn.canTransition(s.getStatus(), ShipmentStatus.DELIVERY_FAILED)) {
                continue;
            }
            s.transitionTo(ShipmentStatus.DELIVERY_FAILED, now);
            s.setAttempts(s.getAttempts() + 1);
            boolean willRetry = s.getAttempts() < 2;
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("tripId", trip.getId());
            extra.put("tripNumber", trip.getNumber());
            extra.put("stage", stop.getKind() == StopKind.PICKUP ? "PICKUP" : "DELIVERY");
            extra.put("reason", reason);
            extra.put("attempt", s.getAttempts());
            extra.put("willRetry", willRetry);
            events.shipmentEvent("ShipmentDeliveryFailed", s, extra);
            if (willRetry) {
                s.transitionTo(ShipmentStatus.READY_FOR_PLANNING, now);
                s.setPoolDate(TimeSupport.nextWorkday(TimeSupport.today(clock)));
                s.setTripId(null);
            }
        }
        return null;
    }

    /**
     * Offer of a shortage row ({@code ShipmentDelivered.shortages[].offerId}, vault 06 §4): the shipment line named by
     * the damage (offer id, SKU / GTIN or product name as the driver app labels it), else the only line of the
     * shipment; {@code null} only when a multi-line shipment's damage names no line.
     */
    static String offerOf(Map<String, Object> damage, List<Map<String, Object>> lines) {
        Object explicit = damage.get("offerId");
        if (explicit != null && !String.valueOf(explicit).isBlank()) {
            return String.valueOf(explicit);
        }
        String label = String.valueOf(Objects.requireNonNullElse(damage.get("label"), "")).trim();
        for (Map<String, Object> line : lines) {
            if (line.get("offerId") == null) {
                continue;
            }
            for (String key : List.of("offerId", "sku", "name")) {
                Object v = line.get(key);
                if (v != null && !label.isEmpty() && (label.equalsIgnoreCase(String.valueOf(v))
                        || label.toLowerCase(java.util.Locale.ROOT).contains(String.valueOf(v).toLowerCase(java.util.Locale.ROOT)))) {
                    return String.valueOf(line.get("offerId"));
                }
            }
        }
        List<Object> offers = lines.stream().map(l -> l.get("offerId")).filter(Objects::nonNull).distinct().toList();
        return offers.size() == 1 ? String.valueOf(offers.get(0)) : null;
    }

    private DriverScanResult addDamage(TripEn trip, TripStopEn stop, JsonNode p) {
        requireStarted(trip);
        List<Map<String, Object>> damages = new ArrayList<>(Objects.requireNonNullElse(json.read(stop.getDamages(), MAPS), List.of()));
        JsonNode d = p.path("damage");
        Map<String, Object> damage = new LinkedHashMap<>();
        damage.put("id", "dmg-" + UUID.randomUUID().toString().substring(0, 8));
        damage.put("sscc", d.path("sscc").asString(""));
        damage.put("label", d.path("label").asString(""));
        damage.put("kind", d.path("kind").asString("DAMAGED_PACKAGING"));
        damage.put("quantity", d.path("quantity").asInt(1));
        damage.put("photos", d.path("photos").asInt(0));
        String offerId = d.path("offerId").asString("");
        if (!offerId.isBlank()) {
            damage.put("offerId", offerId);
        }
        damages.add(damage);
        stop.setDamages(json.write(damages));
        return null;
    }

    /** PoD (SCR-505.04): {@code ShipmentDelivered} with inFull = no MISSING/DAMAGED_GOODS, withinWindow. */
    private DriverScanResult deliver(TripEn trip, TripStopEn stop, JsonNode p, Instant now) {
        requireStarted(trip);
        if (stop.getStatus() != StopStatus.PENDING) {
            return null;
        }
        String signer = p.path("signerName").asString("").trim();
        if (signer.isEmpty()) {
            throw LogisticsErrors.unprocessable("POD_SIGNER_REQUIRED", "Receiver name required");
        }
        if (stop.getArrivedAt() == null) {
            stop.setArrivedAt(now);
        }
        stop.setStatus(StopStatus.DELIVERED);
        stop.setActual(TimeSupport.hhmm(now));
        stop.setCompletedAt(now);
        UUID podId = UUID.randomUUID();
        // The count of the event (offline queue) or the photos already stored for the stop, whichever is larger.
        int stored = podPhotos == null ? 0 : podPhotos.count(stop.getId());
        stop.setPod(json.write(Map.of("podId", podId.toString(), "signerName", signer,
                "photos", Math.max(p.path("photos").asInt(0), stored), "signedAt", now.toString())));
        List<Map<String, Object>> damages = Objects.requireNonNullElse(json.read(stop.getDamages(), MAPS), List.of());
        for (ShipmentEn s : shipments.findByIdIn(json.uuids(stop.getShipmentIds()))) {
            if (!ShipmentEn.canTransition(s.getStatus(), ShipmentStatus.DELIVERED)) {
                continue;
            }
            List<String> ssccs = units.findByShipmentIdOrderBySeq(s.getId()).stream().map(HandlingUnitEn::getSscc).toList();
            List<Map<String, Object>> lines = Objects.requireNonNullElse(json.read(s.getLines(), MAPS), List.of());
            List<Map<String, Object>> shortages = damages.stream()
                    .filter(d -> ssccs.isEmpty() || ssccs.contains(String.valueOf(d.get("sscc"))))
                    .filter(d -> !"DAMAGED_PACKAGING".equals(d.get("kind")))
                    .map(d -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("sscc", d.get("sscc"));
                        m.put("offerId", offerOf(d, lines));
                        m.put("qty", d.get("quantity"));
                        m.put("kind", d.get("kind"));
                        return m;
                    }).toList();
            s.transitionTo(ShipmentStatus.DELIVERED, now);
            s.setDeliveredAt(now);
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("tripId", trip.getId());
            extra.put("tripNumber", trip.getNumber());
            extra.put("deliveredAt", now);
            extra.put("podId", podId);
            extra.put("receivedBy", signer);
            extra.put("inFull", shortages.isEmpty());
            extra.put("shortages", shortages);
            extra.put("withinWindow", !now.isBefore(s.getWindowFrom()) && !now.isAfter(s.getWindowTo()));
            events.shipmentEvent("ShipmentDelivered", s, extra);
            documents.issue(trip, DocumentKind.POD, stop, s.getId(), DocumentStatus.SIGNED);
        }
        return null;
    }

    /** SCR-507.01: every stop needs a status; actual km/cost, vehicle back to AVAILABLE, {@code TripCompleted}. */
    private DriverScanResult finishTrip(TripEn trip, JsonNode p, Instant now) {
        requireStarted(trip);
        List<TripStopEn> all = stops.findByTripIdOrderBySeq(trip.getId());
        List<Integer> open = all.stream().filter(TripStopEn::isOpen).map(TripStopEn::getSeq).toList();
        if (!open.isEmpty()) {
            throw LogisticsErrors.unprocessable("STOPS_OPEN", json.write(Map.of("stops", open)));
        }
        Integer end = p.path("odometer").isNumber() ? p.path("odometer").asInt() : null;
        trip.setEndOdometer(end);
        trip.transitionTo(TripStatus.COMPLETED);
        trip.setFinishedAt(now);
        double km = end != null && trip.getStartOdometer() != null && end > trip.getStartOdometer()
                ? end - trip.getStartOdometer() : trip.getPlannedKm();
        int minutes = trip.getStartedAt() == null ? trip.getPlannedDurationMin()
                : (int) Duration.between(trip.getStartedAt(), now).toMinutes();
        trip.setActualKm(km);
        trip.setActualDurationMin(minutes);
        VehicleTypeEn type = types.findById(trip.getVehicleTypeCode()).orElseThrow();
        BigDecimal actualCost = TariffCalculator.cost(type, km, minutes);
        trip.setActualCost(actualCost);
        vehicles.findById(trip.getVehicleId()).ifPresent(v -> {
            v.setStatus(VehicleStatus.AVAILABLE);
            if (end != null) {
                v.setOdometerKm(end);
            }
        });
        documents.setStatus(trip.getId(), DocumentKind.CMR, DocumentStatus.SIGNED);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tripId", trip.getId());
        payload.put("tripNumber", trip.getNumber());
        payload.put("vehicleId", trip.getVehicleId());
        payload.put("plannedKm", trip.getPlannedKm());
        payload.put("actualKm", km);
        payload.put("plannedCost", LogisticsEventPublisher.money(trip.getPlannedCost()));
        payload.put("actualCost", LogisticsEventPublisher.money(actualCost));
        payload.put("stopsDone", all.stream().filter(s -> s.getStatus() == StopStatus.PICKED_UP
                || s.getStatus() == StopStatus.DELIVERED).count());
        payload.put("stopsFailed", all.stream().filter(s -> s.getStatus() == StopStatus.DELIVERY_FAILED).count());
        payload.put("carrierCompanyId", trip.getCarrierCompanyId());
        events.publish("TripCompleted", "Trip", trip.getId(), payload);
        return null;
    }

    /** Driver GPS fix: rate limited to one per {@code logistics.driver.min-position-interval-s}. */
    @Transactional
    public void position(CarrierScope scope, String email, DriverDtos.PositionInput input) {
        DriverEn driver = currentDriver(scope, email);
        TripEn trip = tripOfDay(driver).filter(t -> t.getStatus() == TripStatus.IN_PROGRESS)
                .orElseThrow(() -> LogisticsErrors.notFound("Trip in progress"));
        VehicleEn v = vehicles.findById(trip.getVehicleId()).orElseThrow(() -> LogisticsErrors.notFound("Vehicle"));
        Instant now = clock.instant();
        if (v.getLastSignalAt() != null
                && Duration.between(v.getLastSignalAt(), now).getSeconds() < props.driver().minPositionIntervalS()) {
            throw new DomainException("TOO_MANY_REQUESTS", HttpStatus.TOO_MANY_REQUESTS, "Position rate limit");
        }
        v.setLastLat(input.lat());
        v.setLastLng(input.lng());
        v.setLastSpeedKmh(input.speedKmh());
        v.setLastSignalAt(now);
    }

    // ------------------------------------------------------------------------------------------- view

    /** Units handled at a stop; {@code forStop} = delivery stop (pickup) or this stop (delivery). */
    List<DriverDtos.DriverHandlingUnit> unitsOf(TripStopEn stop, List<TripStopEn> all) {
        List<String> scanned = json.strings(stop.getScanned());
        List<UUID> ids = json.uuids(stop.getShipmentIds());
        if (ids.isEmpty()) {
            return List.of();
        }
        List<DriverDtos.DriverHandlingUnit> result = new ArrayList<>();
        for (HandlingUnitEn hu : units.findByShipmentIdInOrderBySeq(ids)) {
            int forStop = stop.getKind() == StopKind.DELIVERY ? stop.getSeq() : all.stream()
                    .filter(t -> t.getKind() == StopKind.DELIVERY
                            && json.strings(t.getShipmentIds()).contains(hu.getShipmentId().toString()))
                    .mapToInt(TripStopEn::getSeq).findFirst().orElse(stop.getSeq());
            result.add(new DriverDtos.DriverHandlingUnit(hu.getSscc(), "Paleta " + (result.size() + 1),
                    hu.getWeightKg(), forStop, scanned.contains(Sscc.normalize(hu.getSscc())),
                    hu.isLocked() ? Boolean.TRUE : null));
        }
        return result;
    }

    public DriverDtos.DriverTrip view(TripEn trip) {
        List<TripStopEn> all = stops.findByTripIdOrderBySeq(trip.getId());
        Map<String, ShipmentEn> byId = views.shipmentsOf(all);
        VehicleTypeEn type = types.findById(trip.getVehicleTypeCode()).orElseThrow();
        VehicleEn vehicle = trip.getVehicleId() == null ? null : vehicles.findById(trip.getVehicleId()).orElse(null);
        UUID current = all.stream().filter(TripStopEn::isOpen).min(Comparator.comparingInt(TripStopEn::getSeq))
                .map(TripStopEn::getId).orElse(null);
        List<DriverDtos.DriverStop> stopViews = new ArrayList<>();
        for (TripStopEn s : all) {
            String status = switch (s.getStatus()) {
                case PICKED_UP, DELIVERED, SKIPPED -> "done";
                case DELIVERY_FAILED -> "failed";
                case PENDING -> s.getId().equals(current) ? "current" : "upcoming";
            };
            List<ShipmentEn> served = json.strings(s.getShipmentIds()).stream().map(byId::get).filter(Objects::nonNull).toList();
            boolean pickup = s.getKind() == StopKind.PICKUP;
            stopViews.add(new DriverDtos.DriverStop(s.getId().toString(), s.getSeq(), pickup ? "pickup" : "delivery",
                    pickup && s.getPlace() != null ? s.getCompany() + " · " + s.getPlace() : s.getCompany(),
                    pickup ? s.getPlace() : null, s.getAddress(), s.getWindowFrom(), s.getWindowTo(), s.getPallets(),
                    Math.round(s.getWeightKg() * 10) / 10.0,
                    s.getContactName() == null ? null : new DriverDtos.Contact(s.getContactName(), s.getContactPhone()),
                    !pickup && !served.isEmpty() ? served.get(0).getNumber() : null,
                    views.stopShipments(s, byId), status, s.getArrivedAt() == null ? null : s.getArrivedAt().toString(),
                    unitsOf(s, all), json.strings(s.getForeignScans()),
                    s.getSealNumber() == null ? null : new DriverDtos.DriverSeal(s.getSealNumber(),
                            s.getSealPhotos() == null ? 0 : s.getSealPhotos(),
                            s.getSealRecordedAt() == null ? null : s.getSealRecordedAt().toString()),
                    s.getSealCheck(), json.read(s.getPartialPickup(), DriverDtos.PartialPickup.class),
                    json.read(s.getFailure(), DriverDtos.StopFailure.class),
                    Objects.requireNonNullElse(json.read(s.getDamages(),
                            new TypeReference<List<DriverDtos.DriverDamage>>() {
                            }), List.of()),
                    json.read(s.getPod(), DriverDtos.StopPod.class), s.getLat(), s.getLng(), s.getEta(),
                    s.getLegKm(), s.getLegMinutes()));
        }
        List<DriverDtos.DriverDocument> docs = new ArrayList<>();
        for (TransportDocumentEn d : documentRepo.findByTripIdOrderByCreatedAt(trip.getId())) {
            switch (d.getKind()) {
                case CMR -> docs.add(new DriverDtos.DriverDocument(d.getId().toString(), "CMR", d.getNumber(),
                        "list przewozowy · " + trip.getNumber(), d.getStatus() == DocumentStatus.SIGNED ? "signed" : "pdf"));
                case LOAD_PLAN -> docs.add(new DriverDtos.DriverDocument(d.getId().toString(), "LOAD_PLAN",
                        d.getNumber(), "plan załadunku · " + type.getPallets() + " miejsc", "pdf"));
                case WZ -> docs.add(new DriverDtos.DriverDocument(d.getId().toString(), "WZ", d.getNumber(),
                        "wydanie · " + Objects.requireNonNullElse(d.getStopName(), ""), "signed"));
                default -> {
                }
            }
        }
        String status = switch (trip.getStatus()) {
            case IN_PROGRESS -> "IN_PROGRESS";
            case COMPLETED -> "FINISHED";
            default -> "PLANNED";
        };
        int odometer = trip.getEndOdometer() != null ? trip.getEndOdometer()
                : vehicle != null ? vehicle.getOdometerKm() : 0;
        return new DriverDtos.DriverTrip(trip.getId().toString(), trip.getNumber(), trip.getTripDate().toString(),
                trip.getPlate(), type.getPlanClass(), trip.getPlannedSeal() == null ? "" : trip.getPlannedSeal(),
                trip.getDepotCode(), trip.getStartTime(), Math.round(trip.getPlannedKm() * 10) / 10.0,
                trip.getPlannedDurationMin(), status, trip.getStartOdometer(), trip.getEndOdometer(),
                trip.getStartedAt() == null ? null : trip.getStartedAt().toString(),
                trip.getFinishedAt() == null ? null : trip.getFinishedAt().toString(), odometer, stopViews, docs);
    }
}
