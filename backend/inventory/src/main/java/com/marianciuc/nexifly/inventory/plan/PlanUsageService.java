package com.marianciuc.nexifly.inventory.plan;

import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How much of its plan a company uses in inventory. Counts with SQL rather than through stock's repositories: stock
 * depends on {@code plan} (warehouse limit), so {@code plan} must not depend on stock.
 */
@Service
public class PlanUsageService {

    /** The document limit is per calendar month in Polish time. */
    static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");

    public record PlanUsage(long warehouses, Integer maxWarehouses, int documentsThisMonth,
                            Integer maxDocumentsPerMonth, String period) {
    }

    public record InternalPlanUsage(long warehouses) {
    }

    private final EntitlementsProjection projection;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PlanUsageService(EntitlementsProjection projection, JdbcTemplate jdbc, Clock clock) {
        this.projection = projection;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PlanUsage usage(UUID companyId) {
        Entitlements e = projection.forCompany(companyId);
        String period = YearMonth.now(clock.withZone(ZONE)).toString();
        Integer documents = jdbc.query("SELECT documents FROM plan_usage WHERE company_id = ? AND period = ?",
                (rs, n) -> rs.getInt(1), companyId, period).stream().findFirst().orElse(0);
        return new PlanUsage(warehouses(companyId), e.maxWarehouses(), documents, e.maxDocumentsPerMonth(), period);
    }

    @Transactional(readOnly = true)
    public InternalPlanUsage internalUsage(UUID companyId) {
        return new InternalPlanUsage(warehouses(companyId));
    }

    /** Every warehouse of the company, inactive ones included (same count as the limit check). */
    private long warehouses(UUID companyId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM warehouses WHERE owner_company_id = ?", Long.class,
                companyId);
        return count == null ? 0 : count;
    }
}
