package com.marianciuc.nexifly.logistic.routing;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.logistic.common.LogisticsErrors;
import com.marianciuc.nexifly.logistic.common.TimeSupport;
import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.DriverEn;
import com.marianciuc.nexifly.logistic.domain.Enums.TripStatus;
import com.marianciuc.nexifly.logistic.domain.PlanningRunEn;
import com.marianciuc.nexifly.logistic.domain.TripEn;
import com.marianciuc.nexifly.logistic.domain.TripStopEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.domain.repo.DepotRepository;
import com.marianciuc.nexifly.logistic.domain.repo.DriverRepository;
import com.marianciuc.nexifly.logistic.domain.repo.PlanningRunRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripRepository;
import com.marianciuc.nexifly.logistic.domain.repo.TripStopRepository;
import com.marianciuc.nexifly.logistic.domain.repo.VehicleTypeRepository;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.DriverLegGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.RunGeometry;
import com.marianciuc.nexifly.logistic.routing.TripRoads.LoadedTrip;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Road geometry for a planned run and for the driver's current leg. Reads the trip, then calls GraphHopper outside
 * the database transaction. The matrix ({@code calc_points=false}, {@code distance_cache}) is not involved.
 */
@Service
public class RouteGeometryService {

    private static final EnumSet<TripStatus> DRIVER_VISIBLE = EnumSet.of(TripStatus.APPROVED, TripStatus.IN_PROGRESS);

    private final PlanningRunRepository runs;
    private final TripRepository trips;
    private final TripStopRepository stops;
    private final DepotRepository depots;
    private final VehicleTypeRepository types;
    private final DriverRepository drivers;
    private final RoadGeometry roads;
    private final LogisticsProperties props;
    private final Clock clock;
    private final TransactionTemplate read;
    private final ExecutorService pool;

    public RouteGeometryService(PlanningRunRepository runs, TripRepository trips, TripStopRepository stops,
                                DepotRepository depots, VehicleTypeRepository types, DriverRepository drivers,
                                RoadGeometry roads, LogisticsProperties props, Clock clock,
                                PlatformTransactionManager tx) {
        this.runs = runs;
        this.trips = trips;
        this.stops = stops;
        this.depots = depots;
        this.types = types;
        this.drivers = drivers;
        this.roads = roads;
        this.props = props;
        this.clock = clock;
        this.read = new TransactionTemplate(tx);
        this.read.setReadOnly(true);
        this.pool = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "graphhopper-geometry");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    public RunGeometry forRun(String runId) {
        List<LoadedTrip> loaded = read.execute(status -> loadRun(runId));
        return TripRoads.trace(loaded == null ? List.of() : loaded, roads, pool);
    }

    public DriverLegGeometry forCurrentDriver() {
        LoadedLeg leg = read.execute(status -> loadDriverLeg());
        if (leg == null) {
            return new DriverLegGeometry(false, List.of());
        }
        return TripRoads.driverLeg(leg.profile(), leg.from(), leg.to(), roads);
    }

    private List<LoadedTrip> loadRun(String runId) {
        UUID carrier = props.carrierCompanyId();
        long id;
        try {
            id = Long.parseLong(runId);
        } catch (NumberFormatException e) {
            throw LogisticsErrors.notFound("Planning run " + runId);
        }
        PlanningRunEn run = runs.findById(id).filter(r -> r.getCarrierCompanyId().equals(carrier))
                .orElseThrow(() -> LogisticsErrors.notFound("Planning run " + runId));
        List<LoadedTrip> loaded = new ArrayList<>();
        for (TripEn trip : trips.findByRunIdOrderByRouteSlot(run.getId())) {
            if (trip.getStatus() == TripStatus.CANCELLED) {
                continue;
            }
            loaded.add(new LoadedTrip(trip.getNumber(), profileOf(trip), depotOf(carrier, trip), pointsOf(trip)));
        }
        return loaded;
    }

    private LoadedLeg loadDriverLeg() {
        UUID userId = TenantContext.require().userId();
        DriverEn driver = drivers.findByUserId(userId).orElseThrow(() -> LogisticsErrors.notFound("Driver"));
        LocalDate today = TimeSupport.today(clock);
        List<TripEn> list = trips.findByDriverIdAndTripDateAndStatusInOrderByStartTime(driver.getId(), today,
                DRIVER_VISIBLE);
        TripEn trip = list.stream().filter(t -> t.getStatus() == TripStatus.IN_PROGRESS).findFirst()
                .or(() -> list.stream().filter(t -> t.getStatus() == TripStatus.APPROVED).findFirst())
                .or(() -> list.stream().findFirst())
                .orElse(null);
        if (trip == null) {
            return null;
        }
        List<TripStopEn> ordered = stops.findByTripIdOrderBySeq(trip.getId());
        TripStopEn next = ordered.stream().filter(TripStopEn::isOpen).findFirst().orElse(null);
        if (next == null) {
            return null;
        }
        GeoPoint to = new GeoPoint(next.getLat(), next.getLng());
        GeoPoint from = null;
        for (TripStopEn stop : ordered) {
            if (stop.getSeq() < next.getSeq()) {
                from = new GeoPoint(stop.getLat(), stop.getLng());
            }
        }
        if (from == null) {
            from = depotOf(trip.getCarrierCompanyId(), trip);
        }
        if (from == null) {
            return null;
        }
        return new LoadedLeg(profileOf(trip), from, to);
    }

    private String profileOf(TripEn trip) {
        String profile = types.findById(trip.getVehicleTypeCode()).map(VehicleTypeEn::getProfile).orElse("truck");
        return profile == null || profile.isBlank() ? "truck" : profile;
    }

    private GeoPoint depotOf(UUID carrier, TripEn trip) {
        if (trip.getDepotCode() == null || trip.getDepotCode().isBlank()) {
            return null;
        }
        return depots.findByCarrierCompanyIdAndCode(carrier, trip.getDepotCode())
                .map(this::point)
                .orElse(null);
    }

    private GeoPoint point(DepotEn depot) {
        return new GeoPoint(depot.getLat(), depot.getLng());
    }

    private List<GeoPoint> pointsOf(TripEn trip) {
        return stops.findByTripIdOrderBySeq(trip.getId()).stream()
                .map(s -> new GeoPoint(s.getLat(), s.getLng()))
                .toList();
    }

    private record LoadedLeg(String profile, GeoPoint from, GeoPoint to) {
    }
}
