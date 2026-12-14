package com.marianciuc.nexifly.inventory.plan;

import java.time.Clock;
import java.time.YearMonth;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.PlanErrors;
import com.marianciuc.nexifly.commons.plan.PlanLimit;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Monthly counter of numbered warehouse documents ({@code plan_usage}) and the plan limit on it. Call it next to
 * the number being issued, inside the document's own transaction: a document that fails afterwards rolls its
 * increment back, so it does not consume quota. User-created documents are checked and counted; documents the order
 * saga creates are only counted and never blocked.
 */
@Component
public class PlanUsage {

    private final EntitlementsProjection projection;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PlanUsage(EntitlementsProjection projection, JdbcTemplate jdbc, Clock clock) {
        this.projection = projection;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Limit check and +1 in one operation under the company's entitlement row lock. Throws
     * {@code PLAN_LIMIT_EXCEEDED} (402) when the new count would pass the plan's limit; the caller's transaction then
     * rolls the increment back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void countUserDocument(UUID companyId) {
        Entitlements e = projection.lockForCompany(companyId);
        int count = increment(companyId);
        Integer max = e.max(PlanLimit.DOCUMENTS_PER_MONTH);
        if (max != null && count > max) {
            throw PlanErrors.limitExceeded(PlanLimit.DOCUMENTS_PER_MONTH, max, count - 1L);
        }
    }

    /** +1 without a check, for documents of the order saga. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void countSystemDocument(UUID companyId) {
        increment(companyId);
    }

    @Transactional(readOnly = true)
    public int documentsThisMonth(UUID companyId) {
        return jdbc.query("SELECT documents FROM plan_usage WHERE company_id = ? AND period = ?",
                (rs, n) -> rs.getInt(1), companyId, period(clock)).stream().findFirst().orElse(0);
    }

    private int increment(UUID companyId) {
        Integer count = jdbc.queryForObject("""
                INSERT INTO plan_usage (company_id, period, documents) VALUES (?, ?, 1)
                ON CONFLICT (company_id, period) DO UPDATE SET documents = plan_usage.documents + 1
                RETURNING documents
                """, Integer.class, companyId, period(clock));
        return count == null ? 0 : count;
    }

    /** {@code YYYY-MM} of the clock's instant in Polish time. */
    static String period(Clock clock) {
        return YearMonth.now(clock.withZone(NexlifyTime.ZONE)).toString();
    }
}
