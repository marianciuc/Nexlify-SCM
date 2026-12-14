package com.marianciuc.nexifly.logistic.carrier;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Append-only change history of a fleet (WS-6 §5.16): who changed what and when, with the changed fields before and
 * after. Writers join the transaction of the change ({@code MANDATORY}), so the row commits or rolls back with it.
 * Plain SQL and the Spring {@link ObjectMapper}: slice {@code carrier} depends only on config and platform-commons.
 * Callers pass whitelisted, non-secret fields only (never tokens, passwords or keys).
 */
@Component
public class FleetAudit {

    public static final Set<String> ENTITY_TYPES = Set.of("VEHICLE", "DRIVER", "DEPOT", "PARAMS", "CREW_RATES",
            "SELF_DELIVERY", "RUN", "TRIP");

    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final TypeReference<LinkedHashMap<String, Object>> FIELDS = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;

    public FleetAudit(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Writes one row; {@code before} / {@code after} are serialised as given (field order kept). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(CarrierScope scope, String action, String entityType, String entityId, String entityLabel,
                       Object before, Object after) {
        String email = scope.actorEmail();
        if (email == null || email.isBlank() || (CarrierScope.SYSTEM_ACTOR.equals(email) && scope.actorId() != null)) {
            // A token without an e-mail claim must not fail the change: the user id identifies the actor.
            email = scope.actorId() != null ? scope.actorId().toString() : "unknown";
        }
        insert(scope.carrierId(), scope.actorId(), email, action, entityType, entityId, entityLabel,
                before, after);
    }

    /**
     * Writes a row for the fields that really changed; nothing when none did ({@code false}). With {@code before ==
     * null} (a creation) all {@code after} fields are stored. Keys follow the order of {@code after}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordChanges(CarrierScope scope, String action, String entityType, String entityId,
                                 String entityLabel, Map<String, ?> before, Map<String, ?> after) {
        if (before == null) {
            record(scope, action, entityType, entityId, entityLabel, null, after);
            return true;
        }
        Map<String, Object> was = new LinkedHashMap<>();
        Map<String, Object> now = new LinkedHashMap<>();
        after.forEach((key, value) -> {
            Object old = before.get(key);
            if (!same(old, value)) {
                was.put(key, old);
                now.put(key, value);
            }
        });
        if (now.isEmpty()) {
            return false;
        }
        record(scope, action, entityType, entityId, entityLabel, was, now);
        return true;
    }

    /** Listener and job paths: the carrier comes from the data row, the actor is {@code system}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordSystem(UUID carrierId, String action, String entityType, String entityId, String entityLabel,
                             Map<String, Object> after) {
        insert(carrierId, null, CarrierScope.SYSTEM_ACTOR, action, entityType, entityId, entityLabel, null, after);
    }

    private void insert(UUID carrierId, UUID actorId, String actorEmail, String action, String entityType,
                        String entityId, String entityLabel, Object before, Object after) {
        jdbc.update("""
                INSERT INTO fleet_audit (id, carrier_company_id, at, actor_id, actor_email, action, entity_type,
                                         entity_id, entity_label, before, after)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::json, ?::json)""",
                UUID.randomUUID(), carrierId, Timestamp.from(clock.instant()), actorId, actorEmail, action, entityType,
                cut(entityId, 64), cut(entityLabel, 128), before == null ? null : mapper.writeValueAsString(before),
                after == null ? null : mapper.writeValueAsString(after));
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        }
        return Objects.equals(a, b);
    }

    // ------------------------------------------------------------------------------------------- read

    /**
     * Newest first, rows of {@code scope}'s carrier only. {@code from}/{@code to} are ISO dates (Warsaw, both days
     * included), {@code limit} is clamped to 1…200; malformed values are a 400 {@code VALIDATION_FAILED}.
     */
    @Transactional(readOnly = true)
    public List<FleetAuditView> list(CarrierScope scope, String entityType, String entityId, String actor, String from,
                                     String to, String limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, at, actor_email, action, entity_type, entity_id, entity_label, before::text AS before,
                       after::text AS after FROM fleet_audit WHERE carrier_company_id = ?""");
        List<Object> args = new ArrayList<>();
        args.add(scope.carrierId());
        if (!blank(entityType)) {
            if (!ENTITY_TYPES.contains(entityType)) {
                throw new BadRequestException("Unknown entityType");
            }
            sql.append(" AND entity_type = ?");
            args.add(entityType);
        }
        if (!blank(entityId)) {
            List<String> ids = entityIds(scope, entityType, entityId.trim());
            sql.append(" AND entity_id IN (").append(String.join(",", java.util.Collections.nCopies(ids.size(), "?")))
                    .append(")");
            args.addAll(ids);
        }
        if (!blank(actor)) {
            sql.append(" AND lower(actor_email) = lower(?)");
            args.add(actor.trim());
        }
        if (!blank(from)) {
            sql.append(" AND at >= ?");
            args.add(Timestamp.from(date(from, "from").atStartOfDay(WARSAW).toInstant()));
        }
        if (!blank(to)) {
            sql.append(" AND at < ?");
            args.add(Timestamp.from(date(to, "to").plusDays(1).atStartOfDay(WARSAW).toInstant()));
        }
        sql.append(" ORDER BY at DESC, id DESC LIMIT ?");
        args.add(limit(limit));
        return jdbc.query(sql.toString(), (rs, n) -> new FleetAuditView(rs.getString("id"),
                rs.getObject("at", OffsetDateTime.class).atZoneSameInstant(WARSAW).toOffsetDateTime().toString(),
                rs.getString("actor_email"), rs.getString("action"), rs.getString("entity_type"),
                rs.getString("entity_id"), rs.getString("entity_label"), fields(rs.getString("before")),
                fields(rs.getString("after"))), args.toArray());
    }

    /**
     * Vehicles, drivers and depots are logged under their row UUID (survives a rename). The filter takes that UUID or the
     * current slug / depot code, resolved within the caller's carrier; other values (trip numbers, run ids) match as is.
     */
    private List<String> entityIds(CarrierScope scope, String entityType, String value) {
        List<String> ids = new ArrayList<>(List.of(value));
        String[][] tables = {{"VEHICLE", "vehicles", "slug"}, {"DRIVER", "drivers", "slug"}, {"DEPOT", "depots", "code"}};
        for (String[] t : tables) {
            if (blank(entityType) || t[0].equals(entityType)) {
                ids.addAll(jdbc.queryForList("SELECT id::text FROM " + t[1] + " WHERE carrier_company_id = ? AND (id::text = ? OR "
                        + t[2] + " = ?)", String.class, scope.carrierId(), value, value));
            }
        }
        return ids;
    }

    private Map<String, Object> fields(String json) {
        return json == null ? null : mapper.readValue(json, FIELDS);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static LocalDate date(String value, String name) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeException e) {
            throw new BadRequestException("Parameter '" + name + "' must be an ISO date (yyyy-MM-dd)");
        }
    }

    static int limit(String value) {
        if (blank(value)) {
            return DEFAULT_LIMIT;
        }
        try {
            return (int) Math.max(1, Math.min(MAX_LIMIT, Long.parseLong(value.trim())));
        } catch (NumberFormatException e) {
            throw new BadRequestException("Parameter 'limit' must be an integer");
        }
    }
}
