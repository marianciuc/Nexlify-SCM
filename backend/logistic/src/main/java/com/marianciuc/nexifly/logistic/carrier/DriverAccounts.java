package com.marianciuc.nexifly.logistic.carrier;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Builds the driver profile of a partner fleet from {@code UserInvited} / {@code UserRolesChanged} (WS-6 §5.7): a user of
 * a company that is not the platform and holds {@code FLEET_DRIVER} gets one {@code drivers} row bound by {@code user_id};
 * a removed role or a deactivation makes it {@code INACTIVE}. Plain SQL (slice {@code carrier} sees no domain classes).
 *
 * <p>Safety rules: the platform company is ignored; a {@code user_id} already bound to another carrier is never moved;
 * the event's {@code occurredAt} orders the changes, so a replayed or reordered older event never overrides a newer one
 * (a later event is needed to reactivate a deactivated profile).
 */
@Component
public class DriverAccounts {

    private static final Logger log = LoggerFactory.getLogger(DriverAccounts.class);
    static final String ROLE = "FLEET_DRIVER";

    private final JdbcTemplate jdbc;
    private final FleetAudit audit;
    private final LogisticsProperties props;
    private final Clock clock;

    public DriverAccounts(JdbcTemplate jdbc, FleetAudit audit, LogisticsProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    /** Carrier and status of the profile bound to a user account; empty when there is none. */
    public record Profile(UUID carrierId, String status) {
    }

    /** The profile bound to {@code userId} (by user id only), for {@code CarrierScopeResolver#forDriver}. */
    @Transactional(readOnly = true)
    public java.util.Optional<Profile> profileOf(UUID userId) {
        return jdbc.query("SELECT carrier_company_id, status FROM drivers WHERE user_id = ?",
                (rs, n) -> new Profile(rs.getObject(1, UUID.class), rs.getString(2)), userId).stream().findFirst();
    }

    /** {@link #apply(JsonNode, Instant)} for an event whose time is unknown: now. */
    public boolean apply(JsonNode payload) {
        return apply(payload, null);
    }

    /** @return true when a profile was created or changed */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean apply(JsonNode payload, Instant occurredAt) {
        UUID userId = uuid(payload.path("userId"));
        UUID companyId = uuid(payload.path("companyId"));
        if (userId == null || companyId == null || CarrierScope.ofCarrier(companyId, props).isPlatform()) {
            return false;
        }
        boolean hasRole = false;
        for (JsonNode role : payload.path("roles")) {
            hasRole |= ROLE.equals(role.asString(""));
        }
        String email = payload.path("email").asString("").trim().toLowerCase(Locale.ROOT);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT id, user_id, carrier_company_id, status, account_event_at, email, name, phone
                FROM drivers WHERE user_id = ? FOR UPDATE""", userId);
        Map<String, Object> existing = rows.isEmpty() ? null : rows.getFirst();
        if (existing != null && !companyId.equals(existing.get("carrier_company_id"))) {
            log.warn("User {} is a driver of another carrier, event of company {} ignored", userId, companyId);
            return false;
        }
        if (existing == null && email.isEmpty()) {
            return false;
        }
        if (existing == null) {
            // The carrier's own profile of that e-mail without an account (e.g. recorded by hand) is linked, never a foreign one.
            existing = firstOrNull(jdbc.queryForList("""
                    SELECT id, user_id, carrier_company_id, status, account_event_at, email, name, phone FROM drivers
                    WHERE carrier_company_id = ? AND lower(email) = ? AND user_id IS NULL FOR UPDATE""", companyId, email));
            if (existing == null && jdbc.queryForObject(
                    "SELECT count(*) FROM drivers WHERE carrier_company_id = ? AND lower(email) = ?", Integer.class,
                    companyId, email) > 0) {
                // The e-mail already belongs to another account of this carrier: never throw (the event would be redelivered forever).
                log.warn("E-mail of user {} is already a driver profile of another account of carrier {}, event ignored",
                        userId, companyId);
                return false;
            }
        }
        if (existing != null && existing.get("user_id") == null && !hasRole) {
            return false;
        }
        String status = status(payload, hasRole, existing);
        if (existing == null) {
            if (!hasRole) {
                return false;
            }
            return create(userId, companyId, email, payload, status, occurredAt == null ? clock.instant() : occurredAt);
        }
        Instant last = timestamp(existing.get("account_event_at"));
        if (occurredAt == null && last != null) {
            log.warn("User event without occurredAt for driver of user {} ignored: a newer state is stored", userId);
            return false;
        }
        Instant at = occurredAt == null ? clock.instant() : occurredAt;
        // An equal instant is a tie: only a deactivation wins it, an activation never reactivates.
        if (last != null && (at.isBefore(last) || at.equals(last) && !"INACTIVE".equals(status))) {
            log.info("Stale user event ({} <= {}) for driver of user {} ignored", at, last, userId);
            return false;
        }
        return update(existing, userId, companyId, email, payload, status, at);
    }

    /** INACTIVE when the role is gone or the account is deactivated, otherwise INVITED / ACTIVE as the event says. */
    private static String status(JsonNode payload, boolean hasRole, Map<String, Object> existing) {
        if (!hasRole) {
            return "INACTIVE";
        }
        String s = payload.path("status").asString("");
        return switch (s) {
            case "DEACTIVATED" -> "INACTIVE";
            case "INVITED" -> "INVITED";
            case "ACTIVE" -> "ACTIVE";
            default -> payload.path("active").asBoolean(false) ? "ACTIVE"
                    : existing == null ? "INVITED" : "INACTIVE";
        };
    }

    private boolean create(UUID userId, UUID companyId, String email, JsonNode payload, String status, Instant at) {
        UUID id = UUID.randomUUID();
        String name = text(payload, "name");
        if (name.isEmpty()) {
            name = email.split("@")[0];
        }
        String slug = slug(companyId, email);
        jdbc.update("""
                INSERT INTO drivers (id, slug, carrier_company_id, user_id, name, phone, email, status, source,
                                     account_event_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACCOUNT', ?, ?, ?)""", id, slug, companyId, userId, cut(name, 128),
                cut(text(payload, "phone"), 32), email, status, Timestamp.from(at), Timestamp.from(clock.instant()),
                Timestamp.from(clock.instant()));
        Map<String, Object> after = after(payload, email, status);
        audit.recordSystem(companyId, "DRIVER_LINKED", "DRIVER", id.toString(), name, after);
        return true;
    }

    private boolean update(Map<String, Object> existing, UUID userId, UUID companyId, String email, JsonNode payload,
                           String status, Instant at) {
        UUID id = (UUID) existing.get("id");
        String was = String.valueOf(existing.get("status"));
        String name = text(payload, "name");
        String phone = text(payload, "phone");
        boolean linking = existing.get("user_id") == null;
        boolean emailChanged = !email.isEmpty() && !email.equalsIgnoreCase(String.valueOf(existing.get("email")))
                && jdbc.queryForObject("SELECT count(*) FROM drivers WHERE carrier_company_id = ? AND lower(email) = ? AND id <> ?",
                Integer.class, companyId, email, id) == 0;
        String newName = name.isEmpty() ? String.valueOf(existing.get("name")) : cut(name, 128);
        String newPhone = phone.isEmpty() ? String.valueOf(existing.get("phone")) : cut(phone, 32);
        String newEmail = emailChanged ? email : String.valueOf(existing.get("email"));
        boolean changed = linking || !was.equals(status) || emailChanged || !newName.equals(existing.get("name"))
                || !newPhone.equals(existing.get("phone"));
        jdbc.update("""
                UPDATE drivers SET user_id = ?, status = ?, email = ?, name = ?, phone = ?, source = 'ACCOUNT',
                       account_event_at = ?, updated_at = ? WHERE id = ?""", userId, status, newEmail, newName, newPhone,
                Timestamp.from(at), Timestamp.from(clock.instant()), id);
        if (!changed) {
            return false;
        }
        String action = linking ? "DRIVER_LINKED"
                : "INACTIVE".equals(status) && !"INACTIVE".equals(was) ? "DRIVER_DEACTIVATED" : "DRIVER_UPDATED";
        audit.recordSystem(companyId, action, "DRIVER", id.toString(), newName, after(payload, newEmail, status));
        return true;
    }

    private static Map<String, Object> after(JsonNode payload, String email, String status) {
        String by = payload.path("changedByEmail").asString("").trim();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("email", email);
        after.put("status", status);
        after.put("changedBy", by.isEmpty() ? "users" : by);
        return after;
    }

    private String slug(UUID carrier, String email) {
        String base = ("drv-" + email.split("@")[0].replaceAll("[^a-z0-9]", ""));
        base = cut(base, 56);
        String slug = base;
        for (int i = 2; exists(carrier, slug); i++) {
            slug = base + i;
        }
        return slug;
    }

    private boolean exists(UUID carrier, String slug) {
        return jdbc.queryForObject("SELECT count(*) FROM drivers WHERE carrier_company_id = ? AND slug = ?",
                Integer.class, carrier, slug) > 0;
    }

    private static Map<String, Object> firstOrNull(List<Map<String, Object>> rows) {
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static Instant timestamp(Object value) {
        return value instanceof Timestamp t ? t.toInstant() : value instanceof java.time.OffsetDateTime o ? o.toInstant() : null;
    }

    private static String text(JsonNode payload, String field) {
        return payload.path(field).asString("").trim();
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static UUID uuid(JsonNode node) {
        try {
            return node.isNull() || node.isMissingNode() ? null : UUID.fromString(node.asString(""));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
