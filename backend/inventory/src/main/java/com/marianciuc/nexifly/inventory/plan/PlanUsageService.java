package com.marianciuc.nexifly.inventory.plan;

import java.time.Clock;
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

    /** {@code marketEnabled}: MARKET in this service's entitlements projection (lags users by the event). */
    public record CompanyUsage(long warehouses, Integer maxWarehouses, int documentsThisMonth,
                            Integer maxDocumentsPerMonth, String period, boolean marketEnabled) {
    }

    public record InternalPlanUsage(long warehouses) {
    }

    private final EntitlementsProjection projection;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final PlanUsage planUsage;

    public PlanUsageService(EntitlementsProjection projection, PlanUsage planUsage, JdbcTemplate jdbc, Clock clock) {
        this.projection = projection;
        this.planUsage = planUsage;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CompanyUsage usage(UUID companyId) {
        Entitlements e = projection.forCompany(companyId);
        String period = PlanUsage.period(clock);
        return new CompanyUsage(warehouses(companyId), e.maxWarehouses(), planUsage.documentsThisMonth(companyId),
                e.maxDocumentsPerMonth(), period, e.has(com.marianciuc.nexifly.commons.plan.PlanModule.MARKET));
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
