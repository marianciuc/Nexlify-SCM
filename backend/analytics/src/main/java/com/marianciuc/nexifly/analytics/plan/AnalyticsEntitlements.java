package com.marianciuc.nexifly.analytics.plan;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.PlanFeature;

/**
 * Local copy of each company's entitlements ({@code company_entitlements}), fed by {@code CompanyEntitlementsChanged}
 * through the {@code analytics-demand} group. Same shape as inventory's projection, kept here so analytics depends on
 * no other service. A company without a row is on START.
 */
@Service
public class AnalyticsEntitlements {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AnalyticsEntitlements(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** No row gives {@link Entitlements#startDefaults()}. */
    public Entitlements forCompany(UUID companyId) {
        return jdbc.query("""
                SELECT plan, modules, features, max_warehouses, max_users, max_documents_per_month, version
                FROM company_entitlements WHERE company_id = ?""", (rs, n) -> read(companyId, rs), companyId)
                .stream().findFirst().orElseGet(Entitlements::startDefaults);
    }

    /** Applies the event only when its version is at least the stored one; returns true when applied. */
    public boolean apply(EntitlementsPayload payload) {
        Entitlements e = payload.toEntitlements();
        int updated = jdbc.update("""
                INSERT INTO company_entitlements AS ce (company_id, plan, modules, features, max_warehouses, max_users,
                                                        max_documents_per_month, version, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (company_id) DO UPDATE SET
                    plan = EXCLUDED.plan,
                    modules = EXCLUDED.modules,
                    features = EXCLUDED.features,
                    max_warehouses = EXCLUDED.max_warehouses,
                    max_users = EXCLUDED.max_users,
                    max_documents_per_month = EXCLUDED.max_documents_per_month,
                    version = EXCLUDED.version,
                    updated_at = EXCLUDED.updated_at
                WHERE ce.version <= EXCLUDED.version
                """, payload.companyId(), e.plan().name(), csv(e.modules()), csv(e.features()), e.maxWarehouses(),
                e.maxUsers(), e.maxDocumentsPerMonth(), payload.version(), Timestamp.from(clock.instant()));
        return updated > 0;
    }

    /** 402 {@code FEATURE_NOT_IN_PLAN} (property {@code feature = FORECAST}) unless the plan includes forecasting. */
    public void requireForecast(UUID companyId) {
        forCompany(companyId).requireFeature(PlanFeature.FORECAST);
    }

    /** Companies whose stored plan includes {@code FORECAST} (the nightly job's company list). */
    public List<UUID> companiesWithForecast() {
        return jdbc.queryForList("""
                SELECT company_id FROM company_entitlements
                WHERE (',' || features || ',') LIKE '%,FORECAST,%' ORDER BY company_id""", UUID.class);
    }

    private static String csv(Set<? extends Enum<?>> values) {
        return String.join(",", values.stream().map(Enum::name).sorted().toList());
    }

    private static List<String> list(String csv) {
        return csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(String::trim).toList();
    }

    private static Entitlements read(UUID companyId, ResultSet rs) throws SQLException {
        return new EntitlementsPayload(companyId, rs.getLong("version"), rs.getString("plan"),
                list(rs.getString("modules")), list(rs.getString("features")),
                rs.getObject("max_warehouses", Integer.class), rs.getObject("max_users", Integer.class),
                rs.getObject("max_documents_per_month", Integer.class)).toEntitlements();
    }
}
