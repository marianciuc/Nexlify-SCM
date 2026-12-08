package com.marianciuc.nexifly.analytics.forecast.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/** Append-only journal {@code forecast_audit} (spec §5.17); written in the caller's transaction. */
@Service
public class ForecastAudit {

    public static final String SETTINGS_UPDATED = "SETTINGS_UPDATED";
    public static final String PRODUCT_SETTINGS_UPDATED = "PRODUCT_SETTINGS_UPDATED";
    public static final String RUN_REQUESTED = "RUN_REQUESTED";

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Clock clock;

    public ForecastAudit(JdbcTemplate jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID companyId, Actor actor, String action, UUID productId, Map<String, Object> details) {
        jdbc.update("""
                INSERT INTO forecast_audit (at, company_id, actor_id, actor_email, action, product_id, details)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)""", Timestamp.from(clock.instant()), companyId, actor.id(),
                actor.email(), action, productId, json.writeValueAsString(details));
    }
}
