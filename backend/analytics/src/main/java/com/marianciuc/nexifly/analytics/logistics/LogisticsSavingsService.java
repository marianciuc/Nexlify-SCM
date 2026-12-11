package com.marianciuc.nexifly.analytics.logistics;

import com.marianciuc.nexifly.commons.error.ValidationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Consolidation savings (note 13 §3.1, §5 {@code GET /api/v1/analytics/logistics/savings?from=&to=&depotId=}) from
 * {@code planning_run_facts} (projected from logistic's {@code PlanningRunCompleted}, one row per approved run):
 * savings PLN = Σ (soloCostTotal − planCostTotal), % = Σ savings / Σ soloCostTotal, km and CO₂ saved = Σ solo − Σ plan,
 * grouped by the business date ({@code deliveryDate}) plus the per-run breakdown.
 * <p>
 * Only runs of the platform carrier are counted ({@code carrier_company_id = nexlify.analytics.platform-company-id},
 * WS-6 §5.10): a partner sees its own savings in the trip report of {@code logistic}, never here.
 * <p>
 * ADR-013 / T-AN-02: runs computed on the FALLBACK (haversine) matrix are excluded unless
 * {@code nexlify.analytics.logistics.include-fallback-runs=true} (local stand without GraphHopper, mirrors logistic's
 * {@code logistics.reports.include-fallback-runs}); the number of excluded runs is reported.
 */
@Service
public class LogisticsSavingsService {

    static final int MAX_RANGE_DAYS = 366;
    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final boolean includeFallback;
    private final UUID platformCompanyId;

    @Autowired
    public LogisticsSavingsService(NamedParameterJdbcTemplate jdbc, Clock clock,
                                   @Value("${nexlify.analytics.logistics.include-fallback-runs:false}") boolean includeFallback,
                                   @Value("${nexlify.analytics.platform-company-id:00000000-0000-0000-0000-000000000001}")
                                   UUID platformCompanyId) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.includeFallback = includeFallback;
        this.platformCompanyId = platformCompanyId;
    }

    public LogisticsSavingsService(NamedParameterJdbcTemplate jdbc, Clock clock, boolean includeFallback) {
        this(jdbc, clock, includeFallback, UUID.fromString("00000000-0000-0000-0000-000000000001"));
    }

    public record Totals(int runs, int trips, int shipments, BigDecimal soloCost, BigDecimal planCost, BigDecimal savings,
                         Double savingsPct, BigDecimal kmSolo, BigDecimal kmPlan, BigDecimal kmSaved, BigDecimal co2KgSolo,
                         BigDecimal co2KgPlan, BigDecimal co2KgSaved) {
    }

    public record SeriesPoint(LocalDate date, int runs, BigDecimal soloCost, BigDecimal planCost, BigDecimal savings,
                              Double savingsPct, BigDecimal kmSaved, BigDecimal co2KgSaved) {
    }

    public record RunSavings(String planningRunId, LocalDate deliveryDate, String matrixSource, List<String> depots,
                             Integer shipments, Integer trips, Integer unassigned, BigDecimal soloCost,
                             BigDecimal planCost, BigDecimal savings, Double savingsPct, BigDecimal kmSolo,
                             BigDecimal kmPlan, BigDecimal co2KgSolo, BigDecimal co2KgPlan) {
    }

    /**
     * @param excludedFallbackRuns FALLBACK-matrix runs of the period left out (0 when they are included)
     */
    public record SavingsReport(LocalDate from, LocalDate to, String depotId, boolean fallbackRunsIncluded,
                                int excludedFallbackRuns, Totals totals, List<SeriesPoint> series,
                                List<RunSavings> runs) {
    }

    /** {@code from}/{@code to}: inclusive ISO dates; default = the current month up to today (Europe/Warsaw). */
    public SavingsReport savings(String fromParam, String toParam, String depotId) {
        LocalDate today = LocalDate.now(clock.withZone(ZONE));
        LocalDate from;
        LocalDate to;
        try {
            to = blank(toParam) ? today : LocalDate.parse(toParam.trim());
            from = blank(fromParam) ? to.withDayOfMonth(1) : LocalDate.parse(fromParam.trim());
        } catch (DateTimeParseException e) {
            throw new ValidationException("ANALYTICS_INVALID_RANGE", "from/to must be ISO dates (YYYY-MM-DD)");
        }
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            throw new ValidationException("ANALYTICS_INVALID_RANGE",
                    "from must be ≤ to and the range ≤ " + MAX_RANGE_DAYS + " days");
        }
        String depot = blank(depotId) ? null : depotId.trim().toUpperCase(java.util.Locale.ROOT);

        List<RunSavings> all = jdbc.query("""
                SELECT * FROM planning_run_facts
                WHERE delivery_date BETWEEN :from AND :to
                  AND carrier_company_id = :platform
                  AND (CAST(:depot AS varchar) IS NULL
                       OR ('+' || COALESCE(depot_ids, '') || '+') LIKE ('%+' || CAST(:depot AS varchar) || '+%'))
                ORDER BY delivery_date, planning_run_id
                """, new MapSqlParameterSource("from", from).addValue("to", to).addValue("depot", depot)
                        .addValue("platform", platformCompanyId),
                (rs, i) -> {
                    BigDecimal solo = rs.getBigDecimal("solo_cost_total");
                    BigDecimal plan = rs.getBigDecimal("plan_cost_total");
                    BigDecimal savings = solo != null && plan != null ? solo.subtract(plan) : rs.getBigDecimal("savings");
                    String depots = rs.getString("depot_ids");
                    return new RunSavings(rs.getString("planning_run_id"), rs.getObject("delivery_date", LocalDate.class),
                            rs.getString("matrix_source"), depots == null ? List.of() : List.of(depots.split("\\+")),
                            (Integer) rs.getObject("shipments"), (Integer) rs.getObject("trips"),
                            (Integer) rs.getObject("unassigned"), solo, plan, savings, pct(savings, solo),
                            rs.getBigDecimal("km_solo"), rs.getBigDecimal("km_total"), rs.getBigDecimal("co2_kg_solo"),
                            rs.getBigDecimal("co2_kg_total"));
                });
        List<RunSavings> runs = new ArrayList<>();
        int excluded = 0;
        for (RunSavings r : all) {
            if (!includeFallback && "FALLBACK".equalsIgnoreCase(r.matrixSource())) {
                excluded++;
            } else {
                runs.add(r);
            }
        }
        return new SavingsReport(from, to, depot, includeFallback, excluded, totals(runs), series(runs), runs);
    }

    public static Totals totals(List<RunSavings> runs) {
        Acc a = new Acc();
        runs.forEach(a::add);
        return new Totals(a.runs, a.trips, a.shipments, a.solo, a.plan, a.savings, pct(a.savings, a.solo), a.kmSolo,
                a.kmPlan, a.kmSolo.subtract(a.kmPlan), a.co2Solo, a.co2Plan, a.co2Solo.subtract(a.co2Plan));
    }

    static List<SeriesPoint> series(List<RunSavings> runs) {
        Map<LocalDate, Acc> byDate = new TreeMap<>();
        runs.forEach(r -> byDate.computeIfAbsent(r.deliveryDate(), d -> new Acc()).add(r));
        List<SeriesPoint> points = new ArrayList<>();
        byDate.forEach((date, a) -> points.add(new SeriesPoint(date, a.runs, a.solo, a.plan, a.savings,
                pct(a.savings, a.solo), a.kmSolo.subtract(a.kmPlan), a.co2Solo.subtract(a.co2Plan))));
        return points;
    }

    /** Σ savings / Σ solo as a fraction with 4 decimals (same scale as logistic's {@code savingsShare}). */
    static Double pct(BigDecimal savings, BigDecimal solo) {
        if (savings == null || solo == null || solo.signum() == 0) {
            return null;
        }
        return savings.divide(solo, 4, RoundingMode.HALF_UP).doubleValue();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Sums only runs that carry both solo and plan cost into the money totals (no half-known savings). */
    private static final class Acc {
        int runs;
        int trips;
        int shipments;
        BigDecimal solo = BigDecimal.ZERO;
        BigDecimal plan = BigDecimal.ZERO;
        BigDecimal savings = BigDecimal.ZERO;
        BigDecimal kmSolo = BigDecimal.ZERO;
        BigDecimal kmPlan = BigDecimal.ZERO;
        BigDecimal co2Solo = BigDecimal.ZERO;
        BigDecimal co2Plan = BigDecimal.ZERO;

        void add(RunSavings r) {
            runs++;
            trips += r.trips() == null ? 0 : r.trips();
            shipments += r.shipments() == null ? 0 : r.shipments();
            if (r.soloCost() != null && r.planCost() != null) {
                solo = solo.add(r.soloCost());
                plan = plan.add(r.planCost());
                savings = savings.add(r.soloCost().subtract(r.planCost()));
            }
            if (r.kmSolo() != null && r.kmPlan() != null) {
                kmSolo = kmSolo.add(r.kmSolo());
                kmPlan = kmPlan.add(r.kmPlan());
            }
            if (r.co2KgSolo() != null && r.co2KgPlan() != null) {
                co2Solo = co2Solo.add(nz(r.co2KgSolo()));
                co2Plan = co2Plan.add(nz(r.co2KgPlan()));
            }
        }
    }
}
