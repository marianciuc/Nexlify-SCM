package com.marianciuc.nexifly.logistic.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.Sscc;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DockSlotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.DockSlotStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.DocumentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.StopKind;
import com.marianciuc.nexifly.logistic.domain.HandlingUnitEn;
import com.marianciuc.nexifly.logistic.domain.PickupPointEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TransportDocumentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DockSlotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PickupPointRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TransportDocumentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.planning.PlanningViews;
import com.marianciuc.nexifly.logistic.web.dto.DockDtos;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import com.marianciuc.nexifly.logistic.web.dto.PlanningDtos;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dock slots (vault 38 §4, owned by logistic): every pickup stop of an approved trip books a slot of
 * {@code 30 + 2·HU} min rounded up to 15 at the seller's dock; the seller confirms until 18:00 of D−1, can ask for
 * another window, then loads with LIFO scanning (later stops first) and signs (seal mandatory for TRUCK/SEMI).
 */
@Service
public class DockService {

    public static final String DEADLINE = "18:00";

    private final DockSlotRepository slots;
    private final PickupPointRepository pickupPoints;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final ShipmentRepository shipments;
    private final HandlingUnitRepository units;
    private final VehicleTypeRepository types;
    private final TransportDocumentRepository documents;
    private final LogisticsEventPublisher events;
    private final PlanningViews views;
    private final Json json;
    private final Clock clock;

    /** {@code props} is unused: the signature is recorded in the T-ARCH-01 freeze store. */
    public DockService(DockSlotRepository slots, PickupPointRepository pickupPoints, TripRepository trips,
                       TripStopRepository stops, ShipmentRepository shipments, HandlingUnitRepository units,
                       VehicleTypeRepository types, TransportDocumentRepository documents,
                       LogisticsEventPublisher events, PlanningViews views, LogisticsProperties props, Json json,
                       Clock clock) {
        this.slots = slots;
        this.pickupPoints = pickupPoints;
        this.trips = trips;
        this.stops = stops;
        this.shipments = shipments;
        this.units = units;
        this.types = types;
        this.documents = documents;
        this.events = events;
        this.views = views;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------- creation

    /** Books slots for the pickup stops of an approved trip and publishes {@code DockSlotsAssigned}. */
    public void createForTrip(TripEn trip, List<TripStopEn> tripStops, Map<String, ShipmentEn> byId) {
        Map<UUID, List<DockSlotEn>> byWarehouse = new LinkedHashMap<>();
        for (TripStopEn stop : tripStops) {
            if (stop.getKind() != StopKind.PICKUP) {
                continue;
            }
            PickupPointEn pp = stop.getWarehouseId() == null ? null : pickupPoints.findById(stop.getWarehouseId()).orElse(null);
            int minutes = (int) (Math.ceil((30 + 2.0 * stop.getPallets()) / 15.0) * 15);
            Instant start = TimeSupport.at(trip.getTripDate(), stop.getEta());
            Instant end = start.plus(Duration.ofMinutes(minutes));
            DockSlotEn slot = new DockSlotEn();
            slot.setId(UUID.randomUUID());
            slot.setCarrierCompanyId(trip.getCarrierCompanyId());
            slot.setSlotDate(trip.getTripDate());
            slot.setWarehouseId(stop.getWarehouseId());
            List<ShipmentEn> served = json.strings(stop.getShipmentIds()).stream().map(byId::get).filter(Objects::nonNull).toList();
            slot.setWarehouseOwnerId(pp != null ? pp.getOwnerCompanyId()
                    : served.stream().map(ShipmentEn::getSellerCompanyId).filter(Objects::nonNull).findFirst().orElse(null));
            slot.setWarehouseLabel((pp != null ? pp.getCode() + " · " : "") + stop.getCompany());
            slot.setDock(freeDock(trip.getCarrierCompanyId(), stop.getWarehouseId(), trip.getTripDate(), start, end, pp == null ? 2 : pp.getDockCount()));
            slot.setStartAt(start);
            slot.setEndAt(end);
            slot.setTripId(trip.getId());
            slot.setStopId(stop.getId());
            slot.setRef(served.isEmpty() ? null : served.get(0).shortRef());
            slot.setStatus(DockSlotStatus.PROPOSED);
            slots.save(slot);
            byWarehouse.computeIfAbsent(stop.getWarehouseId() == null ? new UUID(0, 0) : stop.getWarehouseId(),
                    k -> new ArrayList<>()).add(slot);
        }
        byWarehouse.values().forEach(list -> publishAssigned(trip, list, false));
    }

    private void publishAssigned(TripEn trip, List<DockSlotEn> list, boolean reminder) {
        DockSlotEn first = list.get(0);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sellerCompanyId", first.getWarehouseOwnerId());
        payload.put("warehouseId", first.getWarehouseId());
        payload.put("warehouse", first.getWarehouseLabel());
        payload.put("date", first.getSlotDate().toString());
        payload.put("confirmBy", confirmBy(first.getSlotDate()).toString());
        payload.put("reminder", reminder);
        payload.put("carrierCompanyId", first.getCarrierCompanyId());
        payload.put("slots", list.stream().map(s -> Map.of("slotId", s.getId(), "dock", s.getDock(),
                "start", s.getStartAt().toString(), "end", s.getEndAt().toString(),
                "tripNumber", trip == null ? "" : trip.getNumber())).toList());
        events.publish("DockSlotsAssigned", "DockSlot", first.getId(), payload);
    }

    private String freeDock(UUID carrierId, UUID warehouseId, LocalDate date, Instant start, Instant end, int dockCount) {
        List<DockSlotEn> sameDay = slots.findByCarrierCompanyIdAndSlotDateOrderByStartAt(
                carrierId, date)
                .stream().filter(s -> Objects.equals(s.getWarehouseId(), warehouseId)
                        && s.getStatus() != DockSlotStatus.CANCELLED).toList();
        for (int i = 1; i <= Math.max(1, dockCount); i++) {
            String dock = "Rampa " + i;
            boolean busy = sameDay.stream().anyMatch(s -> s.getDock().equals(dock)
                    && s.getStartAt().isBefore(end) && s.getEndAt().isAfter(start));
            if (!busy) {
                return dock;
            }
        }
        return "Rampa 1";
    }

    public void cancelForTrip(UUID tripId) {
        slots.findByTripId(tripId).forEach(s -> s.setStatus(DockSlotStatus.CANCELLED));
    }

    /** Confirmation deadline: 18:00 Europe/Warsaw of the day before loading. */
    public static Instant confirmBy(LocalDate slotDate) {
        return TimeSupport.at(slotDate.minusDays(1), LocalTime.parse(DEADLINE));
    }

    // ------------------------------------------------------------------------------------------- carrier board (SCR-413)

    @Transactional(readOnly = true)
    public OpsDtos.DockBoard board(CarrierScope scope, LocalDate requested) {
        LocalDate date = requested != null ? requested : boardDate(scope);
        List<DockSlotEn> day = slots.findByCarrierCompanyIdAndSlotDateOrderByStartAt(
                scope.carrierId(), date);
        List<String> docks = day.stream().map(DockSlotEn::getDock).distinct().sorted().toList();
        if (docks.isEmpty()) {
            docks = List.of("Rampa 1", "Rampa 2", "Rampa 3", "Rampa 4");
        }
        Map<UUID, String> tripNumbers = tripNumbers(day);
        return new OpsDtos.DockBoard(date.toString(), DEADLINE, docks,
                day.stream().map(s -> new OpsDtos.DockBoardSlot(s.getId().toString(), s.getDock(),
                        s.getStartAt().toString(), s.getEndAt().toString(), s.getRef(), s.getStatus().name())).toList(),
                day.stream().map(s -> new OpsDtos.DockConfirmation(s.getId().toString(), s.getWarehouseLabel(),
                        s.getDock(), s.getStartAt().toString(), s.getEndAt().toString(),
                        tripNumbers.getOrDefault(s.getTripId(), ""), s.getStatus().name(),
                        s.isInfeasible() ? Boolean.TRUE : null,
                        s.getRemindedAt() == null ? null : s.getRemindedAt().toString())).toList());
    }

    private LocalDate boardDate(CarrierScope scope) {
        LocalDate today = TimeSupport.today(clock);
        return slots.findByCarrierCompanyIdAndSlotDateOrderByStartAt(
                scope.carrierId(), today.plusDays(1)).isEmpty()
                && !slots.findByCarrierCompanyIdAndSlotDateOrderByStartAt(
                scope.carrierId(), today).isEmpty()
                ? today : today.plusDays(1);
    }

    /** SCR-413.02: reminds every warehouse with a PROPOSED slot; infeasible ones are reported back. */
    @Transactional
    public OpsDtos.DockReminderResult remind(CarrierScope scope, LocalDate requested) {
        LocalDate date = requested != null ? requested : boardDate(scope);
        Instant now = clock.instant();
        List<DockSlotEn> pending = slots.findByCarrierCompanyIdAndSlotDateOrderByStartAt(
                scope.carrierId(), date)
                .stream().filter(s -> s.getStatus() == DockSlotStatus.PROPOSED).toList();
        Map<UUID, String> tripNumbers = tripNumbers(pending);
        List<String> infeasible = pending.stream().filter(DockSlotEn::isInfeasible)
                .map(s -> tripNumbers.getOrDefault(s.getTripId(), s.getId().toString())).toList();
        Map<UUID, List<DockSlotEn>> byWarehouse = new LinkedHashMap<>();
        pending.stream().filter(s -> !s.isInfeasible()).forEach(s -> {
            s.setRemindedAt(now);
            byWarehouse.computeIfAbsent(s.getWarehouseId() == null ? new UUID(0, 0) : s.getWarehouseId(),
                    k -> new ArrayList<>()).add(s);
        });
        byWarehouse.values().forEach(list -> publishAssigned(trips.findById(list.get(0).getTripId()).orElse(null), list, true));
        return new OpsDtos.DockReminderResult(pending.size() - infeasible.size(), infeasible);
    }

    private Map<UUID, String> tripNumbers(List<DockSlotEn> list) {
        Map<UUID, String> map = new LinkedHashMap<>();
        trips.findAllById(list.stream().map(DockSlotEn::getTripId).filter(Objects::nonNull).distinct().toList())
                .forEach(t -> map.put(t.getId(), t.getNumber()));
        return map;
    }

    // ------------------------------------------------------------------------------------------- seller loading day (SCR-318/319)

    @Transactional(readOnly = true)
    public DockDtos.LoadingDay today() {
        UUID owner = TenantContext.requireCompanyId();
        LocalDate today = TimeSupport.today(clock);
        List<DockSlotEn> upcoming = slots.findByWarehouseOwnerIdAndSlotDateGreaterThanEqualOrderBySlotDateAscStartAtAsc(owner, today);
        LocalDate date = upcoming.isEmpty() ? today : upcoming.get(0).getSlotDate();
        UUID warehouseId = upcoming.isEmpty() ? null : upcoming.get(0).getWarehouseId();
        List<DockSlotEn> day = upcoming.stream()
                .filter(s -> s.getSlotDate().equals(date) && Objects.equals(s.getWarehouseId(), warehouseId))
                .toList();
        PickupPointEn pp = warehouseId == null ? null : pickupPoints.findById(warehouseId).orElse(null);
        if (pp == null && warehouseId == null) {
            pp = pickupPoints.findByOwnerCompanyIdOrderByCode(owner).stream().findFirst().orElse(null);
        }
        int dockCount = pp == null ? 2 : Math.max(1, pp.getDockCount());
        List<DockDtos.DockRef> docks = new ArrayList<>();
        for (int i = 1; i <= dockCount; i++) {
            docks.add(new DockDtos.DockRef("Rampa " + i, "Rampa " + i));
        }
        day.stream().map(DockSlotEn::getDock).distinct()
                .filter(d -> docks.stream().noneMatch(r -> r.id().equals(d)))
                .forEach(d -> docks.add(new DockDtos.DockRef(d, d)));
        Long runId = day.stream().map(s -> trips.findById(s.getTripId()).map(TripEn::getRunId).orElse(null))
                .filter(Objects::nonNull).findFirst().orElse(null);
        return new DockDtos.LoadingDay(pp == null ? "" : pp.getCode(), date.toString(),
                runId == null ? "" : "PLAN/" + runId, confirmBy(date).toString(), docks,
                day.stream().map(this::booking).toList());
    }

    private DockDtos.DockBooking booking(DockSlotEn s) {
        TripEn trip = s.getTripId() == null ? null : trips.findById(s.getTripId()).orElse(null);
        List<TripStopEn> tripStops = trip == null ? List.of() : stops.findByTripIdOrderBySeq(trip.getId());
        TripStopEn stop = tripStops.stream().filter(t -> t.getId().equals(s.getStopId())).findFirst().orElse(null);
        List<DockDtos.LoadingUnit> loading = loadingUnits(s, stop, tripStops);
        VehicleTypeEn type = trip == null ? null : types.findById(trip.getVehicleTypeCode()).orElse(null);
        List<DockDtos.LoadingDocument> docs = new ArrayList<>();
        if (trip != null) {
            String order = stop == null ? "" : views.shipmentsOf(List.of(stop)).values().stream()
                    .map(ShipmentEn::getOrderNumber).filter(Objects::nonNull).findFirst().orElse("");
            boolean signed = s.getStatus() == DockSlotStatus.LOADED || s.getStatus() == DockSlotStatus.SHORT_LOADED;
            for (TransportDocumentEn d : documents.findByTripIdOrderByCreatedAt(trip.getId())) {
                if (d.getKind() == DocumentKind.CMR || (d.getKind() == DocumentKind.WZ && stop != null
                        && Objects.equals(d.getStopSeq(), stop.getSeq()))) {
                    docs.add(new DockDtos.LoadingDocument(d.getNumber(), d.getKind().name(),
                            (d.getKind() == DocumentKind.WZ ? "wydanie · " : "list przewozowy · ") + order,
                            signed ? "SIGNED" : d.getKind() == DocumentKind.CMR ? "TO_SIGN" : "READY"));
                }
            }
        }
        List<PlanningDtos.PlanPallet> plan = trip == null || type == null ? null
                : views.slots(tripStops, type.getPallets());
        return new DockDtos.DockBooking(s.getId().toString(), s.getDock(), s.getStartAt().toString(),
                s.getEndAt().toString(), s.getRef() == null ? "" : s.getRef(), s.getStatus().name(),
                trip == null ? null : trip.getNumber(),
                trip == null || type == null ? null : new DockDtos.VehicleRef(trip.getPlate(), type.getPlanClass()),
                trip == null ? null : trip.getDriverName(), loading.size(),
                s.getRequestedStart() == null ? null : new DockDtos.RequestedWindow(s.getRequestedStart().toString(),
                        s.getRequestedEnd().toString(), s.getRequestedReason()),
                s.getSealNo() != null ? s.getSealNo() : trip == null ? null : trip.getPlannedSeal(),
                loading, json.read(s.getForeignScans(), new tools.jackson.core.type.TypeReference<List<DockDtos.ForeignScan>>() {
                }), plan, docs, s.getShortReason());
    }

    /** Units loaded at this stop, with the delivery stop each one goes to (drives the LIFO order). */
    private List<DockDtos.LoadingUnit> loadingUnits(DockSlotEn slot, TripStopEn stop, List<TripStopEn> tripStops) {
        if (stop == null) {
            return List.of();
        }
        List<String> scanned = json.strings(slot.getScanned());
        List<UUID> ids = json.uuids(stop.getShipmentIds());
        List<DockDtos.LoadingUnit> result = new ArrayList<>();
        int n = 1;
        for (HandlingUnitEn hu : units.findByShipmentIdInOrderBySeq(ids)) {
            int deliveryStop = tripStops.stream()
                    .filter(t -> t.getKind() == StopKind.DELIVERY && json.strings(t.getShipmentIds()).contains(hu.getShipmentId().toString()))
                    .mapToInt(TripStopEn::getSeq).findFirst().orElse(stop.getSeq());
            result.add(new DockDtos.LoadingUnit(hu.getSscc(), "Paleta " + n++, deliveryStop, hu.getWeightKg(),
                    scanned.contains(Sscc.normalize(hu.getSscc()))));
        }
        result.sort(Comparator.comparingInt(DockDtos.LoadingUnit::stop).reversed());
        return result;
    }

    private DockSlotEn ownSlot(String slotId) {
        UUID owner = TenantContext.requireCompanyId();
        DockSlotEn slot;
        try {
            slot = slots.findById(UUID.fromString(slotId)).orElseThrow(() -> LogisticsErrors.notFound("Dock slot"));
        } catch (IllegalArgumentException e) {
            throw LogisticsErrors.notFound("Dock slot");
        }
        if (!owner.equals(slot.getWarehouseOwnerId()) && !owner.equals(slot.getCarrierCompanyId())) {
            throw LogisticsErrors.notFound("Dock slot");
        }
        return slot;
    }

    @Transactional
    public DockDtos.LoadingDay confirm(List<String> ids) {
        Instant now = clock.instant();
        for (String id : ids == null ? List.<String>of() : ids) {
            DockSlotEn slot = ownSlot(id);
            if (now.isAfter(confirmBy(slot.getSlotDate()))) {
                throw LogisticsErrors.conflict("DOCK_SLOT_LOCKED", "The plan for " + slot.getSlotDate() + " has been approved");
            }
            if (slot.getStatus() == DockSlotStatus.PROPOSED) {
                slot.setStatus(DockSlotStatus.CONFIRMED);
            }
        }
        return today();
    }

    @Transactional
    public DockDtos.LoadingDay changeRequest(String slotId, DockDtos.ChangeRequestInput input) {
        DockSlotEn slot = ownSlot(slotId);
        if (slot.getStatus() == DockSlotStatus.IN_LOADING || slot.getStatus() == DockSlotStatus.LOADED
                || slot.getStatus() == DockSlotStatus.SHORT_LOADED) {
            throw LogisticsErrors.conflict("DOCK_SLOT_LOCKED", "Slot already in progress");
        }
        Instant start = Instant.parse(input.start());
        Instant end = Instant.parse(input.end());
        Instant dayStart = TimeSupport.at(slot.getSlotDate(), "06:00");
        Instant dayEnd = TimeSupport.at(slot.getSlotDate(), "18:00");
        List<DockSlotEn> busy = slots.findByCarrierCompanyIdAndSlotDateOrderByStartAt(slot.getCarrierCompanyId(), slot.getSlotDate())
                .stream().filter(o -> !o.getId().equals(slot.getId()) && o.getDock().equals(slot.getDock())
                        && Objects.equals(o.getWarehouseId(), slot.getWarehouseId())
                        && o.getStatus() != DockSlotStatus.CANCELLED).toList();
        if (start.isBefore(dayStart) || end.isAfter(dayEnd) || !end.isAfter(start) || overlaps(busy, start, end)) {
            Duration length = Duration.between(start, end).compareTo(Duration.ofMinutes(30)) < 0
                    ? Duration.ofMinutes(30) : Duration.between(start, end);
            Instant proposal = dayStart;
            while (!proposal.plus(length).isAfter(dayEnd) && overlaps(busy, proposal, proposal.plus(length))) {
                proposal = proposal.plus(Duration.ofMinutes(30));
            }
            slot.setInfeasible(true);
            throw LogisticsErrors.unprocessable("DOCK_SLOT_INFEASIBLE",
                    "Window not feasible for the trip; proposal " + TimeSupport.hhmm(proposal) + "–"
                            + TimeSupport.hhmm(proposal.plus(length)));
        }
        slot.setRequestedStart(start);
        slot.setRequestedEnd(end);
        slot.setRequestedReason(input.reason());
        slot.setInfeasible(false);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("slotId", slot.getId());
        payload.put("sellerCompanyId", slot.getWarehouseOwnerId());
        payload.put("warehouseId", slot.getWarehouseId());
        payload.put("date", slot.getSlotDate().toString());
        payload.put("requestedStart", start.toString());
        payload.put("requestedEnd", end.toString());
        payload.put("reason", input.reason());
        payload.put("carrierCompanyId", slot.getCarrierCompanyId());
        events.publish("DockSlotChanged", "DockSlot", slot.getId(), payload);
        return today();
    }

    private static boolean overlaps(List<DockSlotEn> busy, Instant from, Instant to) {
        return busy.stream().anyMatch(b -> b.getStartAt().isBefore(to) && b.getEndAt().isAfter(from));
    }

    @Transactional
    public DockDtos.LoadingDay start(String slotId) {
        DockSlotEn slot = ownSlot(slotId);
        if (slot.getStatus() == DockSlotStatus.CONFIRMED || slot.getStatus() == DockSlotStatus.PROPOSED) {
            slot.setStatus(DockSlotStatus.IN_LOADING);
        }
        return today();
    }

    /** Scan at the dock; the unknown code stays recorded even though the call answers 422. */
    @Transactional(noRollbackFor = DomainException.class)
    public DockDtos.LoadingDay scan(String slotId, String code) {
        DockSlotEn slot = ownSlot(slotId);
        TripEn trip = trips.findById(slot.getTripId()).orElseThrow(() -> LogisticsErrors.notFound("Trip"));
        List<TripStopEn> tripStops = stops.findByTripIdOrderBySeq(trip.getId());
        TripStopEn stop = tripStops.stream().filter(t -> t.getId().equals(slot.getStopId())).findFirst().orElse(null);
        List<DockDtos.LoadingUnit> loading = loadingUnits(slot, stop, tripStops);
        String normalized = Sscc.normalize(code);
        DockDtos.LoadingUnit target = loading.stream().filter(u -> Sscc.normalize(u.sscc()).equals(normalized))
                .findFirst().orElse(null);
        if (target == null) {
            List<DockDtos.ForeignScan> foreign = new ArrayList<>(json.read(slot.getForeignScans(),
                    new tools.jackson.core.type.TypeReference<List<DockDtos.ForeignScan>>() {
                    }));
            foreign.removeIf(f -> f.sscc().equals(code));
            foreign.add(new DockDtos.ForeignScan(code, "HU_UNKNOWN", null));
            slot.setForeignScans(json.write(foreign));
            throw LogisticsErrors.unprocessable("HU_UNKNOWN", "Unknown handling unit " + code + " for trip " + trip.getNumber());
        }
        DockDtos.LoadingUnit blocking = loading.stream().filter(u -> !u.scanned() && u.stop() > target.stop())
                .max(Comparator.comparingInt(DockDtos.LoadingUnit::stop)).orElse(null);
        if (!target.scanned() && blocking != null) {
            throw LogisticsErrors.unprocessable("HU_WRONG_STOP",
                    "Load later stops first: unit for stop " + target.stop() + ", next is stop " + blocking.stop());
        }
        List<String> scanned = json.strings(slot.getScanned());
        if (!scanned.contains(normalized)) {
            scanned.add(normalized);
        }
        slot.setScanned(json.write(scanned));
        if (slot.getStatus() == DockSlotStatus.CONFIRMED || slot.getStatus() == DockSlotStatus.PROPOSED) {
            slot.setStatus(DockSlotStatus.IN_LOADING);
        }
        return today();
    }

    @Transactional
    public DockDtos.LoadingDay complete(String slotId, DockDtos.CompleteLoadingInput input) {
        DockSlotEn slot = ownSlot(slotId);
        TripEn trip = trips.findById(slot.getTripId()).orElseThrow(() -> LogisticsErrors.notFound("Trip"));
        VehicleTypeEn type = types.findById(trip.getVehicleTypeCode()).orElseThrow();
        String seal = input.sealNo() == null ? "" : input.sealNo().trim();
        if (type.isSealRequired() && seal.isEmpty()) {
            throw LogisticsErrors.unprocessable("SEAL_REQUIRED", "Seal number required for " + type.getPlanClass());
        }
        List<TripStopEn> tripStops = stops.findByTripIdOrderBySeq(trip.getId());
        TripStopEn stop = tripStops.stream().filter(t -> t.getId().equals(slot.getStopId())).findFirst().orElse(null);
        boolean shortLoaded = loadingUnits(slot, stop, tripStops).stream().anyMatch(u -> !u.scanned());
        slot.setStatus(shortLoaded ? DockSlotStatus.SHORT_LOADED : DockSlotStatus.LOADED);
        slot.setSealNo(seal.isEmpty() ? null : seal);
        slot.setShortReason(shortLoaded ? input.shortReason() : null);
        if (stop != null && !seal.isEmpty() && stop.getSealNumber() == null) {
            stop.setSealNumber(seal);
            stop.setSealRecordedAt(clock.instant());
            stop.setSealPhotos(0);
        }
        return today();
    }

    /** Units of a stop's shipments, for the driver app (scanned flags come from the stop itself). */
    public List<HandlingUnitEn> unitsOf(List<UUID> shipmentIds) {
        return shipmentIds.isEmpty() ? List.of() : units.findByShipmentIdInOrderBySeq(shipmentIds);
    }

    public List<ShipmentEn> shipments(List<UUID> ids) {
        return ids.isEmpty() ? List.of() : shipments.findByIdIn(ids);
    }
}
