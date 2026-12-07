package com.marianciuc.nexifly.billing.settlement.report;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The SQL of rozrachunki (spec §5.11): one aggregate query per side and one for payments, grouped by counterparty (never
 * a query per counterparty), plus the item, aging and exception lists. Every query is scoped to one company.
 *
 * <p>An item is a direct invoice of kind DIRECT/ADVANCE that is not cancelled (sales) or a registered supplier INVOICE
 * (purchases); {@code open = gross − credited/adjustments − settled}. The due day of a sales invoice is {@code due_at} in
 * Europe/Warsaw. {@code days} is {@code null} for an advance, 0 when nothing is owed or not yet due, else today − due.
 */
@Component
@RequiredArgsConstructor
public class SettlementQueries {

    public static final String RECEIVABLE = "RECEIVABLE";
    public static final String PAYABLE = "PAYABLE";

    private static final String SALES = """
            SELECT 'RECEIVABLE' AS side, 'SALES_INVOICE' AS target_type, i.id AS id, i.number AS number, i.kind AS kind,
                   i.fa_kind AS fa_kind, i.buyer_counterparty_id AS counterparty_id,
                   COALESCE(s.name, i.buyer_name) AS name, COALESCE(s.nip, i.buyer_nip) AS nip,
                   (i.issued_at AT TIME ZONE 'Europe/Warsaw')::date AS issue_date,
                   (i.due_at AT TIME ZONE 'Europe/Warsaw')::date AS due_date,
                   i.gross_amount - i.credited_amount AS payable, i.settled_amount AS settled,
                   i.gross_amount - i.credited_amount - i.settled_amount AS open_amount, i.split_payment AS split_payment
            FROM invoices i
            LEFT JOIN counterparty_snapshots s ON s.company_id = i.issuer_company_id AND s.counterparty_id = i.buyer_counterparty_id
            WHERE i.issuer_company_id = :company AND i.kind IN ('DIRECT', 'ADVANCE') AND i.status <> 'CANCELLED'
              AND i.buyer_counterparty_id IS NOT NULL""";

    private static final String PURCHASES = """
            SELECT 'PAYABLE' AS side, 'PURCHASE_INVOICE' AS target_type, p.id AS id, p.number AS number, 'INVOICE' AS kind,
                   CAST(NULL AS VARCHAR) AS fa_kind, p.counterparty_id AS counterparty_id,
                   COALESCE(s.name, p.counterparty_name) AS name, COALESCE(s.nip, p.counterparty_nip) AS nip,
                   p.issue_date AS issue_date, p.due_date AS due_date,
                   p.gross + p.adjustments_amount AS payable, p.settled_amount AS settled,
                   p.gross + p.adjustments_amount - p.settled_amount AS open_amount, p.split_payment AS split_payment
            FROM purchase_invoices p
            LEFT JOIN counterparty_snapshots s ON s.company_id = p.company_id AND s.counterparty_id = p.counterparty_id
            WHERE p.company_id = :company AND p.kind = 'INVOICE' AND p.status = 'REGISTERED'""";

    private static final String DAYS = """
            CASE WHEN u.kind = 'ADVANCE' THEN NULL
                 WHEN u.open_amount > 0 AND u.due_date IS NOT NULL THEN GREATEST(0, CAST(:today AS date) - u.due_date)
                 ELSE 0 END""";

    private static final String ORDER_FIRST = "(array_agg(%s ORDER BY t.issue_date DESC, t.number DESC))[1]";

    /** One settlement item with its days overdue ({@code null} for an advance). */
    public record ItemRow(String side, String targetType, UUID id, String number, String kind, String faKind,
                          UUID counterpartyId, String counterpartyName, LocalDate issueDate, LocalDate dueDate,
                          BigDecimal payable, BigDecimal settled, BigDecimal open, boolean splitPayment, Integer days) {
    }

    /** Sums of one side per counterparty: signed open, positive open, overdue open and the oldest overdue days. */
    public record SideTotals(UUID counterpartyId, String name, String nip, LocalDate docDate, BigDecimal openNet,
                             BigDecimal openPositive, BigDecimal overdue, Integer oldestOverdue) {
    }

    /** Unallocated posted counterparty payments per counterparty and the date of the last one. */
    public record PaymentTotals(UUID counterpartyId, String name, String nip, BigDecimal unallocatedIn,
                                BigDecimal unallocatedOut, LocalDate lastPayment) {
    }

    /** An overdue direct sales item, enough to estimate its interest. */
    public record OverdueItem(UUID counterpartyId, LocalDate dueDate, BigDecimal open) {
    }

    public record AgingData(UUID counterpartyId, String name, Map<String, BigDecimal> amounts) {
    }

    public record ExceptionData(String type, UUID counterpartyId, String counterpartyName, UUID documentId,
                                String documentNumber, BigDecimal amount, LocalDate date) {
    }

    public record CardData(String street, String postalCode, String city, String country) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    // ------------------------------------------------------------------------------------------ items

    /** Items of the sides ({@code null} = both) with the {@code days} column; the optional filter is applied inside. */
    private static String items(String side, boolean byCounterparty) {
        String cp = byCounterparty ? " AND %s = :counterparty" : "";
        String sales = SALES + cp.formatted("i.buyer_counterparty_id");
        String purchases = PURCHASES + cp.formatted("p.counterparty_id");
        String union = side == null ? sales + "\nUNION ALL\n" + purchases : RECEIVABLE.equals(side) ? sales : purchases;
        return "SELECT u.*, " + DAYS + " AS days FROM (" + union + ") u";
    }

    private static MapSqlParameterSource params(UUID company, LocalDate today, UUID counterparty) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("company", company).addValue("today", today);
        return counterparty == null ? p : p.addValue("counterparty", counterparty);
    }

    private static final RowMapper<ItemRow> ITEM = (rs, i) -> new ItemRow(rs.getString("side"),
            rs.getString("target_type"), rs.getObject("id", UUID.class), rs.getString("number"), rs.getString("kind"),
            rs.getString("fa_kind"), rs.getObject("counterparty_id", UUID.class), rs.getString("name"),
            date(rs, "issue_date"), date(rs, "due_date"), rs.getBigDecimal("payable"), rs.getBigDecimal("settled"),
            rs.getBigDecimal("open_amount"), rs.getBoolean("split_payment"), integer(rs, "days"));

    /** The open items (open ≠ 0) of one side or both, filtered, most overdue first; {@code limit}/{@code offset} bound the page. */
    public List<ItemRow> openItems(UUID company, LocalDate today, String side, UUID counterparty, boolean overdueOnly,
                                   String bucket, int limit, long offset) {
        MapSqlParameterSource p = params(company, today, counterparty).addValue("limit", limit)
                .addValue("offset", offset);
        String sql = "SELECT * FROM (" + items(side, counterparty != null) + ") t WHERE t.open_amount <> 0"
                + itemFilter(overdueOnly, bucket) + " ORDER BY t.due_date NULLS LAST, t.number, t.id LIMIT :limit OFFSET :offset";
        return jdbc.query(sql, p, ITEM);
    }

    /**
     * The overdue (days &gt; 0) direct sales invoices with something owed of one counterparty, oldest due first; the
     * filter is in the statement, so {@code limit} bounds only the rows that count.
     */
    public List<ItemRow> overdueDirectItems(UUID company, LocalDate today, UUID counterparty, int limit) {
        MapSqlParameterSource p = params(company, today, counterparty).addValue("limit", limit);
        String sql = "SELECT * FROM (" + items(RECEIVABLE, true) + ") t WHERE t.kind = 'DIRECT' AND t.days > 0"
                + " AND t.open_amount > 0 ORDER BY t.due_date NULLS LAST, t.number, t.id LIMIT :limit";
        return jdbc.query(sql, p, ITEM);
    }

    public long countOpenItems(UUID company, LocalDate today, String side, UUID counterparty, boolean overdueOnly,
                               String bucket) {
        String sql = "SELECT count(*) FROM (" + items(side, counterparty != null) + ") t WHERE t.open_amount <> 0"
                + itemFilter(overdueOnly, bucket);
        Long n = jdbc.queryForObject(sql, params(company, today, counterparty), Long.class);
        return n == null ? 0 : n;
    }

    private static String itemFilter(boolean overdueOnly, String bucket) {
        StringBuilder f = new StringBuilder();
        if (overdueOnly) {
            f.append(" AND t.days > 0");
        }
        if (bucket != null) {
            f.append(" AND t.open_amount > 0"); // aging counts amounts owed only: same cells as the drill-down
            int[] r = AgingBuckets.range(bucket);
            f.append(" AND t.days BETWEEN ").append(r[0]).append(" AND ").append(r[1]);
        }
        return f.toString();
    }

    // ------------------------------------------------------------------------------------------ per counterparty

    /** One aggregate query for one side (all items, also settled ones, so a fully paid counterparty still appears). */
    public List<SideTotals> sideTotals(UUID company, LocalDate today, String side, UUID counterparty) {
        String sql = "SELECT t.counterparty_id, " + ORDER_FIRST.formatted("t.name") + " AS name, "
                + ORDER_FIRST.formatted("t.nip") + " AS nip, MAX(t.issue_date) AS doc_date, "
                + "SUM(t.open_amount) AS open_net, "
                + "COALESCE(SUM(t.open_amount) FILTER (WHERE t.open_amount > 0), 0) AS open_pos, "
                + "COALESCE(SUM(t.open_amount) FILTER (WHERE t.days > 0), 0) AS overdue, "
                + "MAX(t.days) FILTER (WHERE t.days > 0) AS oldest FROM (" + items(side, counterparty != null)
                + ") t GROUP BY t.counterparty_id";
        return jdbc.query(sql, params(company, today, counterparty), (rs, i) -> new SideTotals(
                rs.getObject("counterparty_id", UUID.class), rs.getString("name"), rs.getString("nip"),
                date(rs, "doc_date"), rs.getBigDecimal("open_net"), rs.getBigDecimal("open_pos"),
                rs.getBigDecimal("overdue"), integer(rs, "oldest")));
    }

    /** Overdue direct sales items (days > 0, open > 0), one statement for every counterparty. */
    public List<OverdueItem> overdueDirect(UUID company, LocalDate today, UUID counterparty) {
        String sql = "SELECT t.counterparty_id, t.due_date, t.open_amount FROM (" + items(RECEIVABLE, counterparty != null)
                + ") t WHERE t.kind = 'DIRECT' AND t.days > 0 AND t.open_amount > 0";
        return jdbc.query(sql, params(company, today, counterparty), (rs, i) -> new OverdueItem(
                rs.getObject("counterparty_id", UUID.class), date(rs, "due_date"), rs.getBigDecimal("open_amount")));
    }

    /** One aggregate query for the posted counterparty payments (purpose COUNTERPARTY, so the counterparty is set). */
    public List<PaymentTotals> paymentTotals(UUID company, UUID counterparty) {
        String sql = """
                SELECT e.counterparty_id,
                       (array_agg(COALESCE(s.name, e.counterparty_name) ORDER BY e.payment_date DESC, e.number DESC))[1] AS name,
                       (array_agg(COALESCE(s.nip, e.counterparty_nip) ORDER BY e.payment_date DESC, e.number DESC))[1] AS nip,
                       COALESCE(SUM(e.amount - e.allocated_amount) FILTER (WHERE e.direction = 'IN'), 0) AS unalloc_in,
                       COALESCE(SUM(e.amount - e.allocated_amount) FILTER (WHERE e.direction = 'OUT'), 0) AS unalloc_out,
                       MAX(e.payment_date) AS last_payment
                FROM payment_entries e
                LEFT JOIN counterparty_snapshots s ON s.company_id = e.company_id AND s.counterparty_id = e.counterparty_id
                WHERE e.company_id = :company AND e.status = 'POSTED' AND e.purpose = 'COUNTERPARTY'"""
                + (counterparty == null ? "" : " AND e.counterparty_id = :counterparty")
                + " GROUP BY e.counterparty_id";
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("company", company);
        if (counterparty != null) {
            p.addValue("counterparty", counterparty);
        }
        return jdbc.query(sql, p, (rs, i) -> new PaymentTotals(rs.getObject("counterparty_id", UUID.class),
                rs.getString("name"), rs.getString("nip"), rs.getBigDecimal("unalloc_in"),
                rs.getBigDecimal("unalloc_out"), date(rs, "last_payment")));
    }

    /** The address of the latest sales invoice to the counterparty (used when there is no snapshot). */
    public CardData latestCard(UUID company, UUID counterparty) {
        List<CardData> rows = jdbc.query("""
                SELECT buyer_street, buyer_postal_code, buyer_city, buyer_country FROM invoices
                WHERE issuer_company_id = :company AND buyer_counterparty_id = :counterparty
                ORDER BY issued_at DESC, number DESC LIMIT 1""",
                new MapSqlParameterSource().addValue("company", company).addValue("counterparty", counterparty),
                (rs, i) -> new CardData(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    // ------------------------------------------------------------------------------------------ aging

    /** Open amounts (> 0, not advances) of one side per counterparty and bucket, by name. */
    public List<AgingData> aging(UUID company, LocalDate today, String side) {
        StringBuilder cols = new StringBuilder();
        for (String b : AgingBuckets.BUCKETS) {
            int[] r = AgingBuckets.range(b);
            cols.append(", COALESCE(SUM(t.open_amount) FILTER (WHERE t.days BETWEEN ").append(r[0]).append(" AND ")
                    .append(r[1]).append("), 0) AS ").append(b.toLowerCase());
        }
        String sql = "SELECT t.counterparty_id, " + ORDER_FIRST.formatted("t.name") + " AS name" + cols
                + " FROM (" + items(side, false) + ") t WHERE t.open_amount > 0 AND t.kind <> 'ADVANCE'"
                + " GROUP BY t.counterparty_id ORDER BY lower(" + ORDER_FIRST.formatted("t.name") + "), t.counterparty_id";
        return jdbc.query(sql, params(company, today, null), (rs, i) -> {
            Map<String, BigDecimal> amounts = new LinkedHashMap<>();
            for (String b : AgingBuckets.BUCKETS) {
                amounts.put(b, rs.getBigDecimal(b.toLowerCase()));
            }
            return new AgingData(rs.getObject("counterparty_id", UUID.class), rs.getString("name"), amounts);
        });
    }

    // ------------------------------------------------------------------------------------------ exceptions

    private static String exceptions(boolean byCounterparty) {
        return """
                SELECT * FROM (
                  SELECT 'ADVANCE_WITHOUT_PAYMENT' AS type, t.counterparty_id AS counterparty_id, t.name AS counterparty_name,
                         t.id AS document_id, t.number AS document_number, t.open_amount AS amount, t.issue_date AS day, 1 AS ord
                  FROM (""" + items(RECEIVABLE, byCounterparty) + """
                  ) t WHERE t.kind = 'ADVANCE' AND t.open_amount > 0
                  UNION ALL
                  SELECT 'TO_REFUND', t.counterparty_id, t.name, t.id, t.number, -t.open_amount, t.issue_date, 2
                  FROM (""" + items(null, byCounterparty) + """
                  ) t WHERE t.open_amount < 0
                  UNION ALL
                  SELECT 'UNALLOCATED_PAYMENT', e.counterparty_id, COALESCE(s.name, e.counterparty_name), e.id, e.number,
                         e.amount - e.allocated_amount, e.payment_date, 3
                  FROM payment_entries e
                  LEFT JOIN counterparty_snapshots s ON s.company_id = e.company_id AND s.counterparty_id = e.counterparty_id
                  WHERE e.company_id = :company AND e.status = 'POSTED' AND e.purpose = 'COUNTERPARTY'
                    AND e.amount > e.allocated_amount
                  UNION ALL
                  SELECT 'ACKNOWLEDGED_WARNING', e.counterparty_id, COALESCE(s.name, e.counterparty_name, e.party_name), e.id,
                         e.number, e.amount, e.payment_date, 4
                  FROM payment_entries e
                  LEFT JOIN counterparty_snapshots s ON s.company_id = e.company_id AND s.counterparty_id = e.counterparty_id
                  WHERE e.company_id = :company AND e.status = 'POSTED' AND e.acknowledged_warnings IS NOT NULL
                    AND e.acknowledged_warnings <> ''
                ) x""" + (byCounterparty ? " WHERE x.counterparty_id = :counterparty" : "");
    }

    public List<ExceptionData> exceptions(UUID company, LocalDate today, UUID counterparty, int limit, long offset) {
        MapSqlParameterSource p = params(company, today, counterparty).addValue("limit", limit).addValue("offset", offset);
        return jdbc.query("SELECT * FROM (" + exceptions(counterparty != null) + ") y "
                + "ORDER BY y.day DESC, y.ord, y.document_number, y.document_id LIMIT :limit OFFSET :offset", p,
                (rs, i) -> new ExceptionData(rs.getString("type"), rs.getObject("counterparty_id", UUID.class),
                        rs.getString("counterparty_name"), rs.getObject("document_id", UUID.class),
                        rs.getString("document_number"), rs.getBigDecimal("amount"), date(rs, "day")));
    }

    public long countExceptions(UUID company, LocalDate today, UUID counterparty) {
        Long n = jdbc.queryForObject("SELECT count(*) FROM (" + exceptions(counterparty != null) + ") y",
                params(company, today, counterparty), Long.class);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        java.sql.Date d = rs.getDate(column);
        return d == null ? null : d.toLocalDate();
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int v = rs.getInt(column);
        return rs.wasNull() ? null : v;
    }
}
