package com.marianciuc.nexifly.analytics.forecast.service;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.analytics.forecast.domain.ServiceLevel;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductSettingsView;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsInput;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.SettingsView;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.NotFoundException;

/**
 * Company ({@code forecast_settings}) and product ({@code forecast_product_settings}) settings of spec §5.12: no row =
 * defaults with version 0; every save is a versioned upsert (a stale version is
 * {@link OptimisticLockingFailureException}, 409 through {@code OptimisticLockProblemAdvice}) and an audit entry with
 * the values before and after.
 */
@Service
public class ForecastSettingsService {

    static final int NOTE_MAX = 500;

    private final JdbcTemplate jdbc;
    private final ForecastAudit audit;
    private final Clock clock;

    public ForecastSettingsService(JdbcTemplate jdbc, ForecastAudit audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------------------------------------ company

    public SettingsView get(UUID companyId) {
        return jdbc.query("SELECT * FROM forecast_settings WHERE company_id = ?", ForecastSettingsService::view,
                companyId).stream().findFirst().orElseGet(ForecastSettingsService::defaults);
    }

    public SettingsSnapshot snapshot(UUID companyId) {
        return SettingsSnapshot.of(get(companyId));
    }

    @Transactional
    public SettingsView update(UUID companyId, SettingsInput in, Actor actor) {
        List<FieldViolation> errors = new ArrayList<>();
        Optional<ServiceLevel> level = serviceLevel(in.serviceLevel());
        if (level.isEmpty()) {
            errors.add(ForecastErrors.violation("serviceLevel", "serviceLevel must be one of 0.900, 0.950, 0.975, 0.990"));
        }
        range(errors, "reviewWeeks", in.reviewWeeks(), 1, 8);
        range(errors, "overstockWeeks", in.overstockWeeks(), 4, 52);
        range(errors, "deadStockDays", in.deadStockDays(), 30, 365);
        range(errors, "defaultLeadTimeDays", in.defaultLeadTimeDays(), 1, 180);
        version(errors, in.version());
        if (!errors.isEmpty()) {
            throw ForecastErrors.settingsInvalid(errors);
        }
        SettingsView before = get(companyId);
        BigDecimal sl = BigDecimal.valueOf(level.orElseThrow().level()).setScale(3);
        Timestamp now = Timestamp.from(clock.instant());
        int updated = jdbc.update("""
                UPDATE forecast_settings SET service_level = ?, review_weeks = ?, overstock_weeks = ?,
                    dead_stock_days = ?, default_lead_time_days = ?, version = version + 1, updated_at = ?,
                    updated_by_id = ?, updated_by_email = ?
                WHERE company_id = ? AND version = ?""", sl, in.reviewWeeks(), in.overstockWeeks(),
                in.deadStockDays(), in.defaultLeadTimeDays(), now, actor.id(), actor.email(), companyId,
                in.version());
        if (updated == 0) {
            if (before.version() != 0 || in.version() != 0) {
                throw stale("forecast settings");
            }
            updated = jdbc.update("""
                    INSERT INTO forecast_settings (company_id, service_level, review_weeks, overstock_weeks,
                        dead_stock_days, default_lead_time_days, version, updated_at, updated_by_id, updated_by_email)
                    VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, ?)
                    ON CONFLICT (company_id) DO NOTHING""", companyId, sl, in.reviewWeeks(), in.overstockWeeks(),
                    in.deadStockDays(), in.defaultLeadTimeDays(), now, actor.id(), actor.email());
            if (updated == 0) {
                throw stale("forecast settings");
            }
        }
        SettingsView after = get(companyId);
        audit.record(companyId, actor, ForecastAudit.SETTINGS_UPDATED, null,
                beforeAfter(settingsMap(before), settingsMap(after)));
        return after;
    }

    private static SettingsView defaults() {
        SettingsSnapshot d = SettingsSnapshot.DEFAULTS;
        return new SettingsView(SettingsSnapshot.levelText(d.level()), d.reviewWeeks(), d.overstockWeeks(),
                d.deadStockDays(), d.defaultLeadTimeDays(), 0, null, null);
    }

    private static SettingsView view(ResultSet rs, int n) throws SQLException {
        return new SettingsView(rs.getBigDecimal("service_level").setScale(3).toPlainString(),
                rs.getInt("review_weeks"), rs.getInt("overstock_weeks"), rs.getInt("dead_stock_days"),
                rs.getInt("default_lead_time_days"), rs.getLong("version"), instantText(rs, "updated_at"),
                rs.getString("updated_by_email"));
    }

    private static Map<String, Object> settingsMap(SettingsView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("serviceLevel", v.serviceLevel());
        m.put("reviewWeeks", v.reviewWeeks());
        m.put("overstockWeeks", v.overstockWeeks());
        m.put("deadStockDays", v.deadStockDays());
        m.put("defaultLeadTimeDays", v.defaultLeadTimeDays());
        return m;
    }

    private static Optional<ServiceLevel> serviceLevel(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            return ServiceLevel.of(new BigDecimal(text.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------------------------------------ product

    /** 404 {@code NOT_FOUND} unless the product is a product of the company (seen in a snapshot). */
    public ProductSettingsView getProduct(UUID companyId, UUID productId) {
        requireProduct(companyId, productId);
        return productRow(companyId, productId).orElseGet(() -> new ProductSettingsView(productId.toString(), null,
                false, null, 0, null, null));
    }

    /** Stored product settings of the company by product. */
    public Map<UUID, ProductSettingsView> productSettings(UUID companyId) {
        Map<UUID, ProductSettingsView> out = new HashMap<>();
        jdbc.query("SELECT * FROM forecast_product_settings WHERE company_id = ?", rs -> {
            ProductSettingsView v = productView(rs, 0);
            out.put(UUID.fromString(v.productId()), v);
        }, companyId);
        return out;
    }

    @Transactional
    public ProductSettingsView updateProduct(UUID companyId, UUID productId, ProductSettingsInput in, Actor actor) {
        List<FieldViolation> errors = new ArrayList<>();
        if (in.leadTimeDays() != null) {
            range(errors, "leadTimeDays", in.leadTimeDays(), 1, 180);
        }
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        if (note != null && note.length() > NOTE_MAX) {
            errors.add(ForecastErrors.violation("note", "note must have at most " + NOTE_MAX + " characters"));
        }
        version(errors, in.version());
        if (!errors.isEmpty()) {
            throw ForecastErrors.settingsInvalid(errors);
        }
        ProductSettingsView before = getProduct(companyId, productId);
        boolean excluded = Boolean.TRUE.equals(in.excluded());
        Timestamp now = Timestamp.from(clock.instant());
        int updated = jdbc.update("""
                UPDATE forecast_product_settings SET lead_time_days = ?, excluded = ?, note = ?,
                    version = version + 1, updated_at = ?, updated_by_id = ?, updated_by_email = ?
                WHERE company_id = ? AND product_id = ? AND version = ?""", in.leadTimeDays(), excluded, note, now,
                actor.id(), actor.email(), companyId, productId, in.version());
        if (updated == 0) {
            if (before.version() != 0 || in.version() != 0) {
                throw stale("forecast product settings");
            }
            updated = jdbc.update("""
                    INSERT INTO forecast_product_settings (company_id, product_id, lead_time_days, excluded, note,
                        version, updated_at, updated_by_id, updated_by_email)
                    VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?)
                    ON CONFLICT (company_id, product_id) DO NOTHING""", companyId, productId, in.leadTimeDays(),
                    excluded, note, now, actor.id(), actor.email());
            if (updated == 0) {
                throw stale("forecast product settings");
            }
        }
        ProductSettingsView after = productRow(companyId, productId).orElseThrow();
        audit.record(companyId, actor, ForecastAudit.PRODUCT_SETTINGS_UPDATED, productId,
                beforeAfter(productMap(before), productMap(after)));
        return after;
    }

    private void requireProduct(UUID companyId, UUID productId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM product_dim WHERE company_id = ? AND product_id = ?",
                Integer.class, companyId, productId);
        if (n == null || n == 0) {
            throw new NotFoundException("Product " + productId + " not found");
        }
    }

    private Optional<ProductSettingsView> productRow(UUID companyId, UUID productId) {
        return jdbc.query("SELECT * FROM forecast_product_settings WHERE company_id = ? AND product_id = ?",
                ForecastSettingsService::productView, companyId, productId).stream().findFirst();
    }

    private static ProductSettingsView productView(ResultSet rs, int n) throws SQLException {
        return new ProductSettingsView(rs.getString("product_id"), rs.getObject("lead_time_days", Integer.class),
                rs.getBoolean("excluded"), rs.getString("note"), rs.getLong("version"),
                instantText(rs, "updated_at"), rs.getString("updated_by_email"));
    }

    /** Plan decision 12: the override itself (null = none), so clearing then setting reads "— → 21". */
    private static Map<String, Object> productMap(ProductSettingsView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("leadTimeDays", v.leadTimeDays());
        m.put("excluded", v.excluded());
        m.put("note", v.note());
        return m;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static void range(List<FieldViolation> errors, String field, Integer value, int min, int max) {
        if (value == null || value < min || value > max) {
            errors.add(ForecastErrors.violation(field, field + " must be between " + min + " and " + max));
        }
    }

    private static void version(List<FieldViolation> errors, Long version) {
        if (version == null || version < 0) {
            errors.add(ForecastErrors.violation("version", "version is required"));
        }
    }

    private static Map<String, Object> beforeAfter(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("before", before);
        m.put("after", after);
        return m;
    }

    private static OptimisticLockingFailureException stale(String what) {
        return new OptimisticLockingFailureException(what + " were changed by someone else; reload and retry");
    }

    private static String instantText(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant().toString();
    }
}
