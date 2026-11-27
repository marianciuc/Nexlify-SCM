package com.marianciuc.nexifly.logistic.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalTime;
import java.util.UUID;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code logistics.*}: carrier tenant, tariff (ADR-025), planning run and GraphHopper settings.
 *
 * @param carrierCompanyId company that operates the fleet (the platform, capability CARRY)
 */
@ConfigurationProperties("logistics")
public record LogisticsProperties(
        UUID carrierCompanyId,
        Tariff tariff,
        Planning planning,
        GraphHopper graphhopper,
        Shipments shipments,
        Driver driver) {

    public LogisticsProperties {
        if (carrierCompanyId == null) {
            carrierCompanyId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        }
        if (tariff == null) {
            tariff = new Tariff(null, null, null);
        }
        if (planning == null) {
            planning = new Planning(null, null, 0, 0, 0, null, 0, 0, false);
        }
        if (graphhopper == null) {
            graphhopper = new GraphHopper(false, null, 0, 0, 0, null, null, null);
        }
        if (shipments == null) {
            shipments = new Shipments(false);
        }
        if (driver == null) {
            driver = new Driver(0);
        }
    }

    /** ADR-025: P = C_solo · (1 + m) · (1 − d_share · ŝ). */
    public record Tariff(BigDecimal margin, BigDecimal dShare, BigDecimal forecastFill) {
        public Tariff {
            margin = margin == null ? new BigDecimal("0.10") : margin;
            dShare = dShare == null ? new BigDecimal("0.5") : dShare;
            forecastFill = forecastFill == null ? new BigDecimal("0.25") : forecastFill;
        }
    }

    /**
     * @param shiftHours    target shift (10 h); time above it is overtime paid × 1.5 (vault 38 §3)
     * @param maxShiftHours hard shift limit of the vehicle route (13 h, EU 561/2006 simplification)
     */
    public record Planning(String runTime, String cutOff, int timeLimitS, int maxTimeLimitS, int maxIterations,
                           String shiftStart, int shiftHours, int maxShiftHours, boolean schedulerEnabled) {
        public Planning {
            runTime = runTime == null ? "15:00" : runTime;
            cutOff = cutOff == null ? "14:00" : cutOff;
            timeLimitS = timeLimitS <= 0 ? 60 : timeLimitS;
            maxTimeLimitS = maxTimeLimitS <= 0 ? 20 : maxTimeLimitS;
            maxIterations = maxIterations <= 0 ? 2000 : maxIterations;
            shiftStart = shiftStart == null ? "06:00" : shiftStart;
            shiftHours = shiftHours <= 0 ? 10 : shiftHours;
            maxShiftHours = maxShiftHours <= 0 ? 13 : Math.max(maxShiftHours, shiftHours);
        }

        public LocalTime shiftStartTime() {
            return LocalTime.parse(shiftStart);
        }
    }

    /**
     * GraphHopper client and matrix cache (vault 21 §3.4). The cache key is (profile, geohash-8 from, geohash-8 to,
     * osm_version): L1 in memory (≤ {@code cacheMaxEntries} cells, LRU, entries expire after {@code cacheTtl}) in front
     * of the persistent {@code distance_cache} table; {@code GET /info} is re-read every {@code infoRefresh} so a new
     * graph version invalidates both levels. A failure opens the circuit for {@code circuitOpen} (fallback meanwhile).
     */
    public record GraphHopper(boolean enabled, String baseUrl, int timeoutMs, int threads, int cacheMaxEntries,
                              Duration cacheTtl, Duration infoRefresh, Duration circuitOpen) {
        public GraphHopper {
            baseUrl = baseUrl == null ? "http://localhost:8989" : baseUrl;
            timeoutMs = timeoutMs <= 0 ? 2000 : timeoutMs;
            threads = threads <= 0 ? 8 : threads;
            cacheMaxEntries = cacheMaxEntries <= 0 ? 50_000 : cacheMaxEntries;
            cacheTtl = cacheTtl == null ? Duration.ofHours(24) : cacheTtl;
            infoRefresh = infoRefresh == null ? Duration.ofMinutes(10) : infoRefresh;
            circuitOpen = circuitOpen == null ? Duration.ofSeconds(30) : circuitOpen;
        }
    }

    public record Shipments(boolean autoReady) {
    }

    public record Driver(int minPositionIntervalS) {
        public Driver {
            minPositionIntervalS = minPositionIntervalS <= 0 ? 10 : minPositionIntervalS;
        }
    }
}
