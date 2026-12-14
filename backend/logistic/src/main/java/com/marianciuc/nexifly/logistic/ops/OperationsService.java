package com.marianciuc.nexifly.logistic.ops;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.carrier.CarrierGuard;
import com.marianciuc.nexifly.logistic.carrier.CarrierScope;
import com.marianciuc.nexifly.logistic.common.Json;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.domain.Enums.Risk;
import com.marianciuc.nexifly.logistic.domain.Enums.RunStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentKind;
import com.marianciuc.nexifly.logistic.domain.Enums.ShipmentStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.StopStatus;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.ShipmentEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.HandlingUnitRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import com.marianciuc.nexifly.logistic.domain.repo.ShipmentRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.messaging.LogisticsEventPublisher;
import com.marianciuc.nexifly.logistic.planning.PlanningRunService;
import com.marianciuc.nexifly.logistic.tariff.TariffCalculator;
import com.marianciuc.nexifly.logistic.tariff.TariffService;
import com.marianciuc.nexifly.logistic.trip.TripEditing;
import com.marianciuc.nexifly.logistic.web.dto.OpsDtos;
import org.springframework.beans.factory.annotation.Value;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Logistics operations beyond the planner (SCR-401, 404, 407, 414, 415, 418). */
@Service
public class OperationsService {

    private static final EnumSet<ShipmentStatus> POOL = EnumSet.of(ShipmentStatus.AWAITING_READINESS,
            ShipmentStatus.READY_FOR_PLANNING, ShipmentStatus.PLANNED);
    private static final EnumSet<ShipmentStatus> RISK_SCOPE = EnumSet.of(ShipmentStatus.AWAITING_READINESS,
            ShipmentStatus.READY_FOR_PLANNING, ShipmentStatus.PLANNED, ShipmentStatus.PICKED_UP);

    private final ShipmentRepository shipments;
    private final HandlingUnitRepository units;
    private final PlanningRunRepository runs;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final VehicleRepository vehicles;
    private final VehicleTypeRepository types;
    private final TariffService tariff;
    private final TripEditing editing;
    private final LogisticsEventPublisher events;
    private final LogisticsProperties props;
    private final Json json;
    private final Clock clock;
    private final boolean includeFallbackRuns;

    public OperationsService(ShipmentRepository shipments, HandlingUnitRepository units, PlanningRunRepository runs,
                             TripRepository trips, TripStopRepository stops, VehicleRepository vehicles,
                             VehicleTypeRepository types, TariffService tariff, TripEditing editing,
                             LogisticsEventPublisher events, LogisticsProperties props, Json json, Clock clock,
                             @Value("${logistics.reports.include-fallback-runs:false}") boolean includeFallbackRuns) {
        this.shipments = shipments;
        this.units = units;
        this.runs = runs;
        this.trips = trips;
        this.stops = stops;
        this.vehicles = vehicles;
        this.types = types;
        this.tariff = tariff;
        this.editing = editing;
        this.events = events;
        this.props = props;
        this.json = json;
        this.clock = clock;
        this.includeFallbackRuns = includeFallbackRuns;
    }

    // ------------------------------------------------------------------------------------------- pool (SCR-404)

    @Transactional(readOnly = true)
    public List<OpsDtos.PoolListShipment> poolList(CarrierScope scope) {
        return shipments.findByCarrierCompanyIdAndKindInAndStatusInOrderByPoolDateAscNumberAsc(scope.carrierId(),
                        EnumSet.of(ShipmentKind.ORDER, ShipmentKind.DIRECT), POOL).stream()
                .map(s -> new OpsDtos.PoolListShipment(s.getId().toString(), s.getNumber(), s.getSenderName(),
                        s.getReceiverName(), s.getPoolDate().toString(), s.getWindowFrom().toString(),
                        s.getWindowTo().toString(), s.getHuCount(), s.getWeightKg(), s.getStatus().name(),
                        s.getRisk().name(),
                        units.findByShipmentIdOrderBySeq(s.getId()).stream()
                                .map(h -> new OpsDtos.PoolHandlingUnit(h.getSscc(), h.kindLabel(), h.getWeightKg()))
                                .toList(),
                        s.getOrderNumber() != null ? s.getOrderNumber() : s.getSalesOrderNumber(),
                        s.getKind().name()))
                .toList();
    }

    // ------------------------------------------------------------------------------------------- transfers (SCR-414)

    @Transactional(readOnly = true)
    public OpsDtos.TransfersOverview transfers(CarrierScope scope) {
        YearMonth month = YearMonth.from(TimeSupport.today(clock));
        List<OpsDtos.PoolTransfer> list = new ArrayList<>();
        double revenue = 0;
        for (ShipmentEn s : shipments.findByCarrierCompanyIdAndKindOrderByPoolDateDescNumberAsc(scope.carrierId(), ShipmentKind.TRANSFER)) {
            if (s.getStatus() == ShipmentStatus.CANCELLED) {
                continue;
            }
            TripEn trip = s.getTripId() == null ? null : trips.findById(s.getTripId()).orElse(null);
            String status = trip != null ? "INSERTED" : s.getCarryOver() >= 2 ? "NOT_INSERTABLE" : "IN_POOL";
            Integer from = null;
            Integer to = null;
            if (trip != null) {
                for (TripStopEn st : stops.findByTripIdOrderBySeq(trip.getId())) {
                    if (json.strings(st.getShipmentIds()).contains(s.getId().toString())) {
                        if (from == null) {
                            from = st.getSeq();
                        } else {
                            to = st.getSeq();
                        }
                    }
                }
            }
            BigDecimal price = "NOT_INSERTABLE".equals(status) ? null
                    : s.getTransferPrice() != null ? s.getTransferPrice()
                    : s.getSoloCost() == null ? null : tariff.price(scope.carrierId(), s.getSoloCost());
            if (trip != null && price != null && YearMonth.from(trip.getTripDate()).equals(month)) {
                revenue += price.doubleValue();
            }
            list.add(new OpsDtos.PoolTransfer(s.getId().toString(), s.getOrderNumber() != null ? s.getOrderNumber() : s.getNumber(),
                    s.getSenderName(), s.getReceiverName(), s.getHuCount(), s.getWeightKg(), s.getLdm(),
                    s.getWindowTo().atZone(TimeSupport.ZONE).toLocalDate().toString(), status,
                    trip == null ? null : trip.getNumber(), from, to, price == null ? null : price.doubleValue(),
                    trip == null ? null : s.getUpdatedAt().toString()));
        }
        long next = runs.findByCarrierCompanyIdOrderByIdDesc(scope.carrierId()).stream().findFirst().map(PlanningRunEn::getId)
                .map(id -> id + 1).orElse(1188L);
        return new OpsDtos.TransfersOverview(list, Math.round(revenue * 100) / 100.0,
                new OpsDtos.NextRun((int) next, props.planning().runTime()));
    }

    // ------------------------------------------------------------------------------------------- reports (SCR-401)

    @Transactional(readOnly = true)
    public OpsDtos.LogisticsReport report(CarrierScope scope, YearMonth month) {
        List<PlanningRunEn> monthRuns = approvedRuns(scope, month);
        List<TripEn> completed = completedTrips(scope, month);
        Map<String, VehicleTypeEn> typeByCode = new LinkedHashMap<>();
        types.findAll().forEach(t -> typeByCode.put(t.getCode(), t));

        BigDecimal solo = monthRuns.stream().map(PlanningRunEn::getSoloCost).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal plan = monthRuns.stream().map(PlanningRunEn::getPlanCost).reduce(BigDecimal.ZERO, BigDecimal::add);
        double naiveKm = monthRuns.stream().mapToDouble(PlanningRunEn::getNaiveKm).sum();
        double planKm = monthRuns.stream().mapToDouble(PlanningRunEn::getPlanKm).sum();
        // Savings against the platform tariff (solo cost) are the platform's business: a partner sees its own costs only.
        boolean data = scope.isPlatform() && !monthRuns.isEmpty() && solo.signum() > 0;
        Double fill = fill(completed, typeByCode, false);
        Double prevFill = fill(completedTrips(scope, month.minusMonths(1)), typeByCode, false);
        Double otif = otif(scope, month);
        Double prevOtif = otif(scope, month.minusMonths(1));
        String to = completed.stream().map(TripEn::getTripDate).max(LocalDate::compareTo)
                .or(() -> monthRuns.stream().map(PlanningRunEn::getDeliveryDate).max(LocalDate::compareTo))
                .map(LocalDate::toString).orElse(null);

        List<OpsDtos.CostPoint> costSeries = new ArrayList<>();
        List<OpsDtos.EmptyPoint> emptySeries = new ArrayList<>();
        for (int i = 5; i >= 0; i--) {
            YearMonth m = month.minusMonths(i);
            List<PlanningRunEn> r = approvedRuns(scope, m);
            costSeries.add(new OpsDtos.CostPoint(m.toString(),
                    r.stream().map(PlanningRunEn::getPlanCost).reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue(),
                    !scope.isPlatform() ? 0
                            : r.stream().map(PlanningRunEn::getSoloCost).reduce(BigDecimal.ZERO, BigDecimal::add).doubleValue()));
            emptySeries.add(new OpsDtos.EmptyPoint(m.toString(), emptyShare(completedTrips(scope, m)),
                    emptyShare(completedTrips(scope, m.minusYears(1)))));
        }
        List<OpsDtos.ReportRun> runsList = monthRuns.stream()
                .sorted(Comparator.comparing(PlanningRunEn::getDeliveryDate).reversed())
                .map(r -> {
                    List<TripEn> rt = trips.findByRunIdOrderByRouteSlot(r.getId()).stream()
                            .filter(t -> t.getStatus() != TripStatus.CANCELLED).toList();
                    long n = rt.stream().mapToLong(t -> shipments.findByTripId(t.getId()).size()).sum();
                    return new OpsDtos.ReportRun(String.valueOf(r.getId()), r.getId().intValue(),
                            r.getDeliveryDate().toString(), rt.size(), (int) Math.max(n, r.getShipmentsCount()),
                            r.getPlanCost().doubleValue(), !scope.isPlatform() ? 0 : TariffCalculator.savings(r.getSoloCost(), r.getPlanCost()).doubleValue());
                }).toList();
        return new OpsDtos.LogisticsReport(month.toString(), to,
                data ? TariffCalculator.savings(solo, plan).doubleValue() : null,
                data ? TariffCalculator.savingsShare(solo, plan) : null,
                monthRuns.size(), completed.size(),
                data ? Math.round((naiveKm - planKm) * 10) / 10.0 : null,
                data && naiveKm > 0 ? Math.round((naiveKm - planKm) / naiveKm * 1000) / 1000.0 : null,
                fill, fill != null && prevFill != null ? Math.round((fill - prevFill) * 1000) / 10.0 : null,
                fill(completed, typeByCode, true), otif,
                otif != null && prevOtif != null ? Math.round((otif - prevOtif) * 1000) / 10.0 : null,
                costSeries, emptySeries, runsList);
    }

    /** ADR-013: savings of FALLBACK-matrix runs do not count in KPIs (unless enabled for the local stand). */
    private List<PlanningRunEn> approvedRuns(CarrierScope scope, YearMonth m) {
        return runs.findByCarrierCompanyIdAndStatusAndDeliveryDateBetweenOrderByDeliveryDate(scope.carrierId(),
                        RunStatus.APPROVED, m.atDay(1), m.atEndOfMonth()).stream()
                .filter(r -> includeFallbackRuns || r.getMatrixSource() == MatrixSource.GRAPHHOPPER)
                .toList();
    }

    private List<TripEn> completedTrips(CarrierScope scope, YearMonth m) {
        return trips.findByCarrierCompanyIdAndStatusAndTripDateBetween(scope.carrierId(), TripStatus.COMPLETED, m.atDay(1),
                m.atEndOfMonth());
    }

    private static Double fill(List<TripEn> list, Map<String, VehicleTypeEn> types, boolean ldm) {
        if (list.isEmpty()) {
            return null;
        }
        return Math.round(list.stream().mapToDouble(t -> {
            VehicleTypeEn type = types.get(t.getVehicleTypeCode());
            return ldm ? t.getPeakLdm() / Math.max(0.1, type.getLdm()) : t.getPeakWeightKg() / Math.max(1, type.getPayloadKg());
        }).average().orElse(0) * 1000) / 1000.0;
    }

    private double emptyShare(List<TripEn> list) {
        double total = 0;
        double empty = 0;
        for (TripEn t : list) {
            total += t.getPlannedKm();
            empty += PlanningRunService.emptyKm(t, stops.findByTripIdOrderBySeq(t.getId()));
        }
        return total == 0 ? 0 : Math.round(empty / total * 1000) / 10.0;
    }

    /** On time in full: delivered inside the window without shortages, share of delivered shipments. */
    private Double otif(CarrierScope scope, YearMonth m) {
        List<TripEn> list = completedTrips(scope, m);
        int delivered = 0;
        int ok = 0;
        for (TripEn t : list) {
            for (TripStopEn s : stops.findByTripIdOrderBySeq(t.getId())) {
                if (s.getStatus() != StopStatus.DELIVERED && s.getStatus() != StopStatus.DELIVERY_FAILED) {
                    continue;
                }
                delivered++;
                boolean inWindow = s.getActual() != null && s.getActual().compareTo(s.getWindowTo()) <= 0;
                if (s.getStatus() == StopStatus.DELIVERED && inWindow && "[]".equals(s.getDamages())) {
                    ok++;
                }
            }
        }
        return delivered == 0 ? null : Math.round(ok * 1000.0 / delivered) / 1000.0;
    }

    // ------------------------------------------------------------------------------------------- live map (SCR-407)

    @Transactional(readOnly = true)
    public List<OpsDtos.LiveVehicle> live(CarrierScope scope) {
        Instant now = clock.instant();
        List<OpsDtos.LiveVehicle> result = new ArrayList<>();
        for (TripEn t : trips.findByCarrierCompanyIdAndStatusIn(scope.carrierId(), EnumSet.of(TripStatus.IN_PROGRESS))) {
            List<TripStopEn> list = stops.findByTripIdOrderBySeq(t.getId());
            TripStopEn next = list.stream().filter(TripStopEn::isOpen).findFirst().orElse(null);
            TripStopEn lastDone = list.stream().filter(s -> !s.isOpen()).reduce((a, b) -> b).orElse(null);
            VehicleEn v = t.getVehicleId() == null ? null : vehicles.findById(t.getVehicleId()).orElse(null);
            double lat;
            double lng;
            if (v != null && v.getLastLat() != null) {
                lat = v.getLastLat();
                lng = v.getLastLng();
            } else if (lastDone != null) {
                lat = lastDone.getLat();
                lng = lastDone.getLng();
            } else {
                lat = list.isEmpty() ? 52.07 : list.get(0).getLat();
                lng = list.isEmpty() ? 19.48 : list.get(0).getLng();
            }
            int delay = next == null ? 0 : delayMinutes(t, next, now);
            String eta = next == null ? "" : TimeSupport.hhmmOfMinutes(TimeSupport.minutes(next.getEta()) + delay);
            Instant signal = v != null && v.getLastSignalAt() != null ? v.getLastSignalAt()
                    : t.getStartedAt() != null ? t.getStartedAt() : now;
            result.add(new OpsDtos.LiveVehicle(t.getNumber(), t.getPlate(), t.getRouteSlot(), lat, lng,
                    next == null ? list.size() : next.getSeq(), list.size(), eta, delay, signal.toString(),
                    Math.round(t.getPlannedKm() * 10) / 10.0));
        }
        return result;
    }

    /** Minutes behind the planned ETA of the next open stop (0 when on time). */
    private int delayMinutes(TripEn t, TripStopEn next, Instant now) {
        Instant planned = TimeSupport.at(t.getTripDate(), next.getEta());
        long late = Duration.between(planned, now).toMinutes();
        return (int) Math.max(0, late);
    }

    // ------------------------------------------------------------------------------------------- at risk (SCR-415)

    /** Delivery risk from the slack to the window end (T-RISK: HIGH < 30 min, MEDIUM < 90 min). */
    static Risk riskOf(long slackMin) {
        return slackMin < 30 ? Risk.HIGH : slackMin < 90 ? Risk.MEDIUM : Risk.LOW;
    }

    record Assessment(ShipmentEn shipment, TripEn trip, long slackMin, Risk risk, String cause) {
    }

    private Assessment assess(ShipmentEn s, Instant now) {
        TripEn trip = s.getTripId() == null ? null : trips.findById(s.getTripId()).orElse(null);
        Instant expected;
        String cause;
        if (trip != null && s.getDeliveryEta() != null) {
            int delay = 0;
            if (trip.getStatus() == TripStatus.IN_PROGRESS) {
                TripStopEn next = stops.findByTripIdOrderBySeq(trip.getId()).stream().filter(TripStopEn::isOpen)
                        .findFirst().orElse(null);
                delay = next == null ? 0 : delayMinutes(trip, next, now);
            }
            expected = s.getDeliveryEta().plus(Duration.ofMinutes(delay));
            cause = delay > 0 ? "Opóźnienie kursu " + trip.getNumber() + " o " + delay + " min"
                    : "Planowany przyjazd blisko końca okna dostawy";
        } else {
            // Not planned yet: earliest realistic delivery = the later of now + 3 h and the window start.
            Instant earliest = now.plus(Duration.ofHours(3));
            expected = earliest.isAfter(s.getWindowFrom()) ? earliest : s.getWindowFrom();
            cause = s.getStatus() == ShipmentStatus.AWAITING_READINESS
                    ? "Towar nie jest jeszcze gotowy do odbioru" : "Przesyłka nie ma jeszcze kursu";
        }
        long slack = Duration.between(expected, s.getWindowTo()).toMinutes();
        return new Assessment(s, trip, slack, riskOf(slack), cause);
    }

    /** Recomputes the risks of platform shipments every 5 min and publishes {@code DeliveryRiskChanged} on every change. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    @SchedulerLock(name = "logistic-delivery-risk-refresh", lockAtMostFor = "PT4M", lockAtLeastFor = "PT30S")
    @Transactional
    public void refreshRisks() {
        Instant now = clock.instant();
        LocalDate horizon = TimeSupport.today(clock).plusDays(1);
        UUID platform = CarrierScope.platformSystem(props).carrierId();
        for (ShipmentEn s : shipments.findByCarrierCompanyIdAndStatusIn(platform, RISK_SCOPE)) {
            if (s.getPoolDate().isAfter(horizon)) {
                continue;
            }
            Assessment a = assess(s, now);
            if (a.risk() != s.getRisk()) {
                Risk previous = s.getRisk();
                s.setRisk(a.risk());
                s.setRiskCause(a.cause());
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("previousRisk", previous.name());
                extra.put("risk", a.risk().name());
                extra.put("slackMin", a.slackMin());
                extra.put("cause", a.cause());
                extra.put("tripNumber", a.trip() == null ? null : a.trip().getNumber());
                extra.put("deliveryEta", s.getDeliveryEta());
                events.shipmentEvent("DeliveryRiskChanged", s, extra);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<OpsDtos.AtRiskShipment> atRisk(CarrierScope scope) {
        Instant now = clock.instant();
        LocalDate horizon = TimeSupport.today(clock).plusDays(1);
        return shipments.findByCarrierCompanyIdAndStatusIn(scope.carrierId(), RISK_SCOPE).stream()
                .filter(s -> !s.getPoolDate().isAfter(horizon))
                .map(s -> assess(s, now))
                .filter(a -> a.risk() != Risk.LOW || a.shipment().getRisk() != Risk.LOW)
                .sorted(Comparator.comparingLong(Assessment::slackMin))
                .map(this::atRiskView)
                .toList();
    }

    private OpsDtos.AtRiskShipment atRiskView(Assessment a) {
        ShipmentEn s = a.shipment();
        Risk risk = a.risk() == Risk.LOW ? s.getRisk() : a.risk();
        long shift = Math.max(30, 60 - a.slackMin());
        String from = TimeSupport.hhmm(s.getWindowFrom().plus(Duration.ofMinutes(shift)));
        String to = TimeSupport.hhmm(s.getWindowTo().plus(Duration.ofMinutes(shift)));
        return new OpsDtos.AtRiskShipment(s.getId().toString(), s.getNumber(), s.getReceiverName(), s.getSenderName(),
                s.getWindowFrom().toString(), s.getWindowTo().toString(), (int) a.slackMin(), risk.name(), a.cause(),
                a.trip() == null ? null : a.trip().getNumber(), new OpsDtos.HhmmWindow(from, to),
                TimeSupport.nextWorkday(s.getPoolDate()).toString(),
                s.getNotifiedAt() == null ? null : s.getNotifiedAt().toString());
    }

    /**
     * DLG-410: NOTIFY informs the buyer (event), SHIFT_WINDOW moves the window by the proposal, REPLAN takes the
     * shipment off its trip and returns it to the pool of the next workday (picked-up shipments cannot be replanned).
     */
    @Transactional
    public OpsDtos.AtRiskActionResult atRiskAction(CarrierScope scope, String id, OpsDtos.AtRiskActionInput input) {
        UUID shipmentId;
        try {
            shipmentId = UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            throw LogisticsErrors.notFound("Shipment");
        }
        ShipmentEn own = CarrierGuard.load(shipments, shipmentId, scope, ShipmentEn::getCarrierCompanyId, "Shipment");
        return atRiskAction(own.getId().toString(), input);
    }

    /** The shipment is checked by the caller; signature recorded in the T-ARCH-01 freeze store. */
    private OpsDtos.AtRiskActionResult atRiskAction(String id, OpsDtos.AtRiskActionInput input) {
        ShipmentEn s = shipments.findById(UUID.fromString(id)).orElseThrow(() -> LogisticsErrors.notFound("Shipment"));
        Instant now = clock.instant();
        OpsDtos.AtRiskShipment before = atRiskView(assess(s, now));
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("action", input.action());
        extra.put("message", input.message());
        switch (input.action()) {
            case "NOTIFY" -> s.setNotifiedAt(now);
            case "SHIFT_WINDOW" -> {
                long shift = Math.max(30, 60 - assess(s, now).slackMin());
                s.setWindowFrom(s.getWindowFrom().plus(Duration.ofMinutes(shift)));
                s.setWindowTo(s.getWindowTo().plus(Duration.ofMinutes(shift)));
                s.setNotifiedAt(now);
            }
            case "REPLAN" -> {
                if (s.getStatus() == ShipmentStatus.PICKED_UP) {
                    throw LogisticsErrors.conflict("SHIPMENT_ALREADY_PICKED_UP", s.getNumber());
                }
                if (s.getTripId() != null) {
                    editing.detachShipment(s.getTripId(), s.getId());
                    s.setTripId(null);
                }
                if (s.getStatus() == ShipmentStatus.PLANNED) {
                    s.transitionTo(ShipmentStatus.READY_FOR_PLANNING, now);
                }
                LocalDate next = TimeSupport.nextWorkday(s.getPoolDate());
                Duration move = Duration.ofDays(next.toEpochDay() - s.getPoolDate().toEpochDay());
                s.setPoolDate(next);
                s.setWindowFrom(s.getWindowFrom().plus(move));
                s.setWindowTo(s.getWindowTo().plus(move));
                s.setDeliveryEta(null);
                s.setPickupEta(null);
            }
            default -> throw LogisticsErrors.unprocessable("AT_RISK_ACTION_UNKNOWN", input.action());
        }
        Assessment after = assess(s, now);
        s.setRisk(after.risk());
        s.setRiskCause(after.cause());
        extra.put("risk", after.risk().name());
        extra.put("slackMin", after.slackMin());
        extra.put("windowFrom", s.getWindowFrom());
        extra.put("windowTo", s.getWindowTo());
        extra.put("poolDate", s.getPoolDate().toString());
        events.shipmentEvent("DeliveryRiskChanged", s, extra);
        return new OpsDtos.AtRiskActionResult(input.action(), before);
    }

    // ------------------------------------------------------------------------------------------- settings (SCR-418)

    public OpsDtos.PlanningSettings settings(CarrierScope scope) {
        return new OpsDtos.PlanningSettings(props.planning().runTime(), props.planning().cutOff(),
                tariff.margin().doubleValue(), tariff.dShare().doubleValue(),
                tariff.forecastFill(scope.carrierId()).doubleValue(), props.planning().timeLimitS());
    }

    public static boolean same(Object a, Object b) {
        return Objects.equals(a, b);
    }
}
