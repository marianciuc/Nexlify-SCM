package com.marianciuc.nexifly.inventory.plan;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.plan.Entitlements;
import com.marianciuc.nexifly.commons.plan.EntitlementsPayload;
import com.marianciuc.nexifly.commons.plan.PlanModule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Local copy of each company's entitlements ({@code company_entitlements}), fed by {@code CompanyEntitlementsChanged}
 * from users. Limits are checked against it, never against the JWT. A company without a row is on START.
 */
@Service
public class EntitlementsProjection {

    private static final String SELECT = """
            SELECT plan, modules, features, max_warehouses, max_users, max_documents_per_month, version
            FROM company_entitlements WHERE company_id = ?""";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public EntitlementsProjection(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** No row → {@link Entitlements#startDefaults()}. */
    @Transactional(readOnly = true)
    public Entitlements forCompany(UUID companyId) {
        return jdbc.query(SELECT, (rs, n) -> read(companyId, rs), companyId).stream().findFirst()
                .orElseGet(Entitlements::startDefaults);
    }

    /**
     * Locks the company's row until the end of the caller's transaction (creating it with START when missing), so
     * two concurrent limit checks of one company run one after the other.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Entitlements lockForCompany(UUID companyId) {
        Entitlements start = Entitlements.startDefaults();
        jdbc.update("""
                INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                                  max_documents_per_month, version, updated_at)
                VALUES (?, ?, '', '', ?, ?, ?, 0, ?)
                ON CONFLICT (company_id) DO NOTHING
                """, companyId, start.plan().name(), start.maxWarehouses(), start.maxUsers(),
                start.maxDocumentsPerMonth(), Timestamp.from(clock.instant()));
        return jdbc.queryForObject(SELECT + " FOR UPDATE", (rs, n) -> read(companyId, rs), companyId);
    }

    /**
     * The one MARKET gate for offers: a seller may put an offer on the marketplace (create, resume, import) only with
     * the MARKET module, otherwise {@code MODULE_NOT_ENABLED} (402). Pausing and archiving need no module.
     * <p>Reads under the company's row lock ({@link #lockForCompany}) inside the caller's transaction: a MARKET-off
     * event ({@link #apply} + pause, one transaction) waits until the activation commits and then pauses it, or the
     * activation waits for the event and sees MARKET off.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireMarket(UUID sellerCompanyId) {
        lockForCompany(sellerCompanyId).requireModule(PlanModule.MARKET);
    }

    /**
     * For actions that must not fail (moderator activation): without MARKET the offer stays off the marketplace.
     * Same row lock as {@link #requireMarket}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasMarket(UUID sellerCompanyId) {
        return lockForCompany(sellerCompanyId).has(PlanModule.MARKET);
    }

    /**
     * Applies the event only when {@code payload.version()} >= the stored one. Returns true when applied. The upsert
     * locks the company's row until the caller's transaction commits (the listener pauses offers in that same
     * transaction).
     */
    @Transactional
    boolean apply(EntitlementsPayload payload) {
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

    private static String csv(Set<? extends Enum<?>> values) {
        return String.join(",", values.stream().map(Enum::name).sorted().toList());
    }

    private static List<String> list(String csv) {
        return csv == null || csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(String::trim).toList();
    }

    private static Entitlements read(UUID companyId, ResultSet rs) throws SQLException {
        return new EntitlementsPayload(companyId, rs.getLong("version"), rs.getString("plan"),
                list(rs.getString("modules")), list(rs.getString("features")),
                rs.getObject("max_warehouses", Integer.class), rs.getObject("max_users", Integer.class),
                rs.getObject("max_documents_per_month", Integer.class)).toEntitlements();
    }
}
