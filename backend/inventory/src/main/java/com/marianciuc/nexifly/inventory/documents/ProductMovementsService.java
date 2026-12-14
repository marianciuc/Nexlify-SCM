package com.marianciuc.nexifly.inventory.documents;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.commons.web.PageResponse;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.Ids;
import com.marianciuc.nexifly.inventory.product.ProductService;

/** "Where did it go": the batch movement journal of one product across the company's warehouses, newest first. */
@Service
public class ProductMovementsService {

    private static final int MAX_SIZE = 200;

    /**
     * {@code actor}: user id that booked the movement (stored on the movement since V22; older rows: the poster of the
     * document with the same number, type, instant and warehouse). Null for transfers, relocations and system rows.
     * {@code counterpartyId}/{@code counterpartyName}: the counterparty of the document that booked the movement;
     * {@code tradeOrderNumber}: number of the direct sales / purchase order of that document (both null otherwise).
     * {@code kind}: RECEIPT, ISSUE, TRANSFER (MM), RELOCATE, STOCKTAKE (INW) or CORRECTION (PZK, cost only).
     */
    public record MovementRow(Instant at, String kind, String documentNumber, String documentType,
                              String warehouseCode, String batchNo, int quantity, String orderNumber,
                              String actor, String counterpartyId, String counterpartyName,
                              String tradeOrderNumber) {
    }

    private final ProductService products;
    private final NamedParameterJdbcTemplate jdbc;

    public ProductMovementsService(ProductService products, NamedParameterJdbcTemplate jdbc) {
        this.products = products;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PageResponse<MovementRow> movements(String rawId, String from, String to, String warehouse,
                                               String counterpartyId, int page, int size) {
        UUID company = Caller.companyId();
        UUID id = ProductService.id(rawId);
        products.require(company, id);
        int pageSize = Math.min(MAX_SIZE, Math.max(1, size));
        int pageNo = Math.max(0, page);
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("id", id).addValue("company", company);
        StringBuilder where = new StringBuilder("WHERE b.offer_id = :id AND b.seller_company_id = :company");
        Instant start = instant(from, false);
        if (start != null) {
            where.append(" AND m.at >= :from");
            params.addValue("from", java.sql.Timestamp.from(start));
        }
        Instant end = instant(to, true);
        if (end != null) {
            where.append(" AND m.at < :to");
            params.addValue("to", java.sql.Timestamp.from(end));
        }
        if (warehouse != null && !warehouse.isBlank()) {
            UUID wh = Ids.uuidOrNull(warehouse.trim());
            if (wh != null) {
                where.append(" AND w.id = :wh");
                params.addValue("wh", wh);
            } else {
                where.append(" AND w.code = :whCode");
                params.addValue("whCode", warehouse.trim());
            }
        }
        if (counterpartyId != null && !counterpartyId.isBlank()) {
            UUID cp = Ids.uuidOrNull(counterpartyId.trim());
            if (cp == null) {
                throw new BadRequestException("Invalid counterpartyId: " + counterpartyId);
            }
            where.append(" AND m.counterparty_id = :cp");
            params.addValue("cp", cp);
        }
        String join = """
                FROM batch_movements m
                JOIN batches b ON b.id = m.batch_id
                JOIN warehouses w ON w.id = b.warehouse_id
                """;
        Long total = jdbc.queryForObject("SELECT count(*) " + join + where, params, Long.class);
        params.addValue("limit", pageSize).addValue("offset", (long) pageNo * pageSize);
        List<MovementRow> rows = jdbc.query("""
                SELECT m.at, m.document_type, m.document_no, m.quantity, m.order_no, b.batch_no, w.code,
                       COALESCE(m.actor, d.posted_by) AS posted_by, m.counterparty_id, cp.name AS counterparty_name,
                       td.trade_order_no
                """ + join + """
                LEFT JOIN counterparties cp ON cp.id = m.counterparty_id AND cp.company_id = :company
                -- the document number is unique per company (uq_stock_documents_number): this join cannot multiply rows
                LEFT JOIN stock_documents td ON td.owner_company_id = :company AND td.number = m.document_no
                    AND td.type = m.document_type AND td.trade_order_no IS NOT NULL
                LEFT JOIN stock_documents d ON m.actor IS NULL AND d.owner_company_id = :company
                    AND d.number = m.document_no AND d.type = m.document_type AND d.posted_at = m.at
                    AND b.warehouse_id IN (d.warehouse_id, d.target_warehouse_id)
                """ + where + " ORDER BY m.at DESC, m.id DESC LIMIT :limit OFFSET :offset", params,
                ProductMovementsService::row);
        long count = total == null ? 0 : total;
        return new PageResponse<>(rows, pageNo, pageSize, count, (int) ((count + pageSize - 1) / pageSize));
    }

    private static MovementRow row(ResultSet rs, int i) throws SQLException {
        String type = rs.getString("document_type");
        int qty = rs.getInt("quantity");
        return new MovementRow(rs.getTimestamp("at").toInstant(), kind(type, qty), rs.getString("document_no"), type,
                rs.getString("code"), rs.getString("batch_no"), qty, rs.getString("order_no"), rs.getString("posted_by"),
                rs.getObject("counterparty_id", UUID.class) == null ? null
                        : rs.getObject("counterparty_id", UUID.class).toString(),
                rs.getString("counterparty_name"), rs.getString("trade_order_no"));
    }

    static String kind(String type, int quantity) {
        return switch (type == null ? "" : type) {
            case "INW" -> "STOCKTAKE";
            case "PZK" -> "CORRECTION";
            case "MM" -> "TRANSFER";
            case "RELOCATE" -> "RELOCATE";
            default -> quantity >= 0 ? "RECEIPT" : "ISSUE";
        };
    }

    /** A day ({@code YYYY-MM-DD}, local time; {@code to} includes the whole day) or an ISO instant. */
    private static Instant instant(String raw, boolean upper) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.trim();
        try {
            if (v.length() <= 10) {
                LocalDate d = LocalDate.parse(v);
                return (upper ? d.plusDays(1) : d).atStartOfDay(NexlifyTime.ZONE).toInstant();
            }
            return Instant.parse(v);
        } catch (DateTimeParseException e) {
            throw new BadRequestException("Invalid date: " + raw);
        }
    }
}
