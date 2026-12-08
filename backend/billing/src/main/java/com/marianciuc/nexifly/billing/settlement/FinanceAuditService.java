package com.marianciuc.nexifly.billing.settlement;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.commons.context.TenantContext;
import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.commons.web.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import com.marianciuc.nexifly.billing.settlement.SettlementDtos.AuditEntryView;

/**
 * Read-only view of the finance action log (spec §5.14, §7.3), newest first, of the caller's company. {@code from} and
 * {@code to} are Warsaw days, both inclusive. Page size is clamped to 1…100.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class FinanceAuditService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int TYPE_MAX = 24;

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    public PageResponse<AuditEntryView> list(UUID entityId, String entityType, LocalDate from, LocalDate to, Pageable p) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BadRequestException("from must not be after to");
        }
        if (entityType != null && entityType.length() > TYPE_MAX) {
            throw new BadRequestException("entityType must be at most " + TYPE_MAX + " characters");
        }
        MapSqlParameterSource args = new MapSqlParameterSource("company", TenantContext.requireCompanyId());
        StringBuilder where = new StringBuilder(" WHERE company_id = :company");
        if (entityId != null) {
            where.append(" AND entity_id = :entityId");
            args.addValue("entityId", entityId);
        }
        if (entityType != null && !entityType.isBlank()) {
            where.append(" AND entity_type = :entityType");
            args.addValue("entityType", entityType.trim());
        }
        if (from != null) {
            where.append(" AND at >= :from");
            args.addValue("from", at(from));
        }
        if (to != null) {
            where.append(" AND at < :toExclusive");
            args.addValue("toExclusive", at(to.plusDays(1)));
        }
        int size = Math.clamp(p.getPageSize(), 1, MAX_PAGE_SIZE);
        Long total = jdbc.queryForObject("SELECT count(*) FROM finance_audit" + where, args, Long.class);
        long count = total == null ? 0 : total;
        List<AuditEntryView> rows = count == 0 ? List.of() : jdbc.query(
                "SELECT id, at, actor_email, action, entity_type, entity_id, entity_number, details::text AS details"
                        + " FROM finance_audit" + where + " ORDER BY at DESC, id LIMIT :limit OFFSET :offset",
                args.addValue("limit", size).addValue("offset", (long) p.getPageNumber() * size),
                (rs, i) -> new AuditEntryView(rs.getString("id"), rs.getObject("at", OffsetDateTime.class).toInstant()
                        .toString(), rs.getString("actor_email"), rs.getString("action"), rs.getString("entity_type"),
                        rs.getString("entity_id"), rs.getString("entity_number"), details(rs.getString("details"))));
        return PageResponse.of(rows, p.getPageNumber(), size, count);
    }

    private static OffsetDateTime at(LocalDate day) {
        return day.atStartOfDay(NexlifyTime.ZONE).toInstant().atOffset(ZoneOffset.UTC);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> details(String text) {
        return text == null ? Map.of() : json.readValue(text, Map.class);
    }
}
