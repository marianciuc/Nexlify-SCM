package com.marianciuc.nexifly.logistic.config;

import java.math.BigDecimal;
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
            planning = new Planning(null, null, 0, 0, 0, null, 0, false);
        }
        if (graphhopper == null) {
            graphhopper = new GraphHopper(false, null, 0, 0);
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

    public record Planning(String runTime, String cutOff, int timeLimitS, int maxTimeLimitS, int maxIterations,
                           String shiftStart, int shiftHours, boolean schedulerEnabled) {
        public Planning {
            runTime = runTime == null ? "15:00" : runTime;
            cutOff = cutOff == null ? "14:00" : cutOff;
            timeLimitS = timeLimitS <= 0 ? 60 : timeLimitS;
            maxTimeLimitS = maxTimeLimitS <= 0 ? 30 : maxTimeLimitS;
            maxIterations = maxIterations <= 0 ? 2000 : maxIterations;
            shiftStart = shiftStart == null ? "06:00" : shiftStart;
            shiftHours = shiftHours <= 0 ? 10 : shiftHours;
        }

        public LocalTime shiftStartTime() {
            return LocalTime.parse(shiftStart);
        }
    }

    public record GraphHopper(boolean enabled, String baseUrl, int timeoutMs, int threads) {
        public GraphHopper {
            baseUrl = baseUrl == null ? "http://localhost:8989" : baseUrl;
            timeoutMs = timeoutMs <= 0 ? 2000 : timeoutMs;
            threads = threads <= 0 ? 8 : threads;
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
