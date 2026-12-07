package com.marianciuc.nexifly.inventory.trade.report;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.marianciuc.nexifly.commons.error.BadRequestException;
import com.marianciuc.nexifly.commons.error.FieldViolation;
import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.Caller;
import com.marianciuc.nexifly.inventory.common.CostVisibility;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportDtos.PurchaseReportPage;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportDtos.PurchaseReportRow;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportDtos.PurchaseTotals;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportDtos.SalesReportPage;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportDtos.SalesReportRow;
import com.marianciuc.nexifly.inventory.trade.report.TradeReportDtos.SalesTotals;

/**
 * Sales and purchase reports over {@code trade_line_facts}: non-reversed facts of the caller's company, grouped in SQL
 * (labels joined there too), one query per page plus one for the totals. The existing index
 * {@code (company_id, kind, posted_at)} serves the range scan.
 */
@Service
@Transactional(readOnly = true)
public class TradeReportService {

    public static final String TRADE_REPORT_RANGE_INVALID = "TRADE_REPORT_RANGE_INVALID";
    public static final int MAX_PAGE_SIZE = 200;
    public static final int MAX_CSV_ROWS = 10_000;
    static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    static final LocalDate MAX_DATE = LocalDate.of(2100, 12, 31);
    static final int MAX_RANGE_DAYS = 366;

    public enum GroupBy {
        COUNTERPARTY("f.counterparty_id::text", "COALESCE(c.name, f.counterparty_id::text)",
                "LEFT JOIN counterparties c ON c.id = f.counterparty_id", "f.counterparty_id, c.name",
                "COUNT(DISTINCT f.counterparty_id)"),
        PRODUCT("f.product_id::text", "COALESCE(p.sku || ' — ' || p.name, f.product_id::text)",
                "LEFT JOIN products p ON p.id = f.product_id", "f.product_id, p.sku, p.name",
                "COUNT(DISTINCT f.product_id)"),
        MONTH("to_char(f.posted_at AT TIME ZONE 'Europe/Warsaw', 'YYYY-MM')",
                "to_char(f.posted_at AT TIME ZONE 'Europe/Warsaw', 'YYYY-MM')", "",
                "to_char(f.posted_at AT TIME ZONE 'Europe/Warsaw', 'YYYY-MM')",
                "COUNT(DISTINCT to_char(f.posted_at AT TIME ZONE 'Europe/Warsaw', 'YYYY-MM'))");

        final String key;
        final String label;
        final String join;
        final String groupBy;
        final String countGroups;

        GroupBy(String key, String label, String join, String groupBy, String countGroups) {
            this.key = key;
            this.label = label;
            this.join = join;
            this.groupBy = groupBy;
            this.countGroups = countGroups;
        }

        public static GroupBy parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return COUNTERPARTY;
            }
            try {
                return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("groupBy must be counterparty, product or month");
            }
        }
    }

    /** A validated report request: the inclusive dates and the half-open instant range they stand for. */
    public record ReportQuery(LocalDate from, LocalDate to, Instant fromInstant, Instant toInstant, GroupBy groupBy,
                              UUID counterpartyId, UUID productId) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final java.time.Clock clock;

    public TradeReportService(NamedParameterJdbcTemplate jdbc, java.time.Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public ReportQuery query(LocalDate from, LocalDate to, String groupBy, UUID counterpartyId, UUID productId) {
        LocalDate today = LocalDate.now(clock.withZone(NexlifyTime.ZONE));
        LocalDate start = from != null ? from : today.withDayOfMonth(1);
        LocalDate end = to != null ? to : today;
        bounded(start, "from");
        bounded(end, "to");
        if (end.isBefore(start)) {
            throw rangeInvalid("to", "to must not be before from");
        }
        if (ChronoUnit.DAYS.between(start, end) > MAX_RANGE_DAYS) {
            throw rangeInvalid("to", "The range must not exceed " + MAX_RANGE_DAYS + " days");
        }
        return new ReportQuery(start, end, start.atStartOfDay(NexlifyTime.ZONE).toInstant(),
                end.plusDays(1).atStartOfDay(NexlifyTime.ZONE).toInstant(), GroupBy.parse(groupBy), counterpartyId,
                productId);
    }

    public SalesReportPage sales(ReportQuery q, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNo = Math.max(0, page);
        boolean cost = CostVisibility.canSeeCost();
        List<SalesReportRow> rows = salesRows(q, cost, pageSize, (long) pageNo * pageSize);
        Totals t = totals(q, "SALE", cost);
        return new SalesReportPage(rows, pageNo, pageSize, t.groups(), pages(t.groups(), pageSize), salesTotals(t, cost));
    }

    public PurchaseReportPage purchases(ReportQuery q, int page, int size) {
        int pageSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        int pageNo = Math.max(0, page);
        List<PurchaseReportRow> rows = purchaseRows(q, pageSize, (long) pageNo * pageSize);
        Totals t = totals(q, "PURCHASE", false);
        return new PurchaseReportPage(rows, pageNo, pageSize, t.groups(), pages(t.groups(), pageSize),
                new PurchaseTotals(t.quantity(), t.sum(), average(t.sum(), t.quantity())));
    }

    /** Every row of the filtered set for the CSV export; more than {@link #MAX_CSV_ROWS} is refused. */
    public List<SalesReportRow> allSales(ReportQuery q, boolean cost) {
        List<SalesReportRow> rows = salesRows(q, cost, MAX_CSV_ROWS + 1, 0);
        tooMany(rows.size());
        return rows;
    }

    public List<PurchaseReportRow> allPurchases(ReportQuery q) {
        List<PurchaseReportRow> rows = purchaseRows(q, MAX_CSV_ROWS + 1, 0);
        tooMany(rows.size());
        return rows;
    }

    private List<SalesReportRow> salesRows(ReportQuery q, boolean cost, int limit, long offset) {
        // cogsNet sums the known costs only (a fact without a cost snapshot adds nothing); nothing else is carried.
        return jdbc.query(select(q, "SALE", "SUM(f.cost_net)", limit, offset), params(q, "SALE", limit, offset),
                (rs, i) -> {
                    BigDecimal revenue = money(rs.getBigDecimal("amount"));
                    if (!cost) {
                        return new SalesReportRow(rs.getString("grp_key"), rs.getString("grp_label"), rs.getLong("qty"),
                                revenue, null, null, null);
                    }
                    BigDecimal cogs = money(rs.getBigDecimal("cost"));
                    return new SalesReportRow(rs.getString("grp_key"), rs.getString("grp_label"), rs.getLong("qty"),
                            revenue, cogs, revenue.subtract(cogs), marginPct(revenue.subtract(cogs), revenue));
                });
    }

    private List<PurchaseReportRow> purchaseRows(ReportQuery q, int limit, long offset) {
        return jdbc.query(select(q, "PURCHASE", "NULL::numeric", limit, offset), params(q, "PURCHASE", limit, offset),
                (rs, i) -> {
                    BigDecimal amount = money(rs.getBigDecimal("amount"));
                    long qty = rs.getLong("qty");
                    return new PurchaseReportRow(rs.getString("grp_key"), rs.getString("grp_label"), qty, amount,
                            average(amount, qty));
                });
    }

    private static String select(ReportQuery q, String kind, String costExpr, int limit, long offset) {
        GroupBy g = q.groupBy();
        return "SELECT " + g.key + " AS grp_key, " + g.label + " AS grp_label, SUM(f.base_quantity) AS qty, "
                + "SUM(f.amount_net) AS amount, " + costExpr + " AS cost FROM trade_line_facts f " + g.join + " "
                + where(q) + " GROUP BY " + g.groupBy + " ORDER BY SUM(f.amount_net) DESC, 2, 1 "
                + "LIMIT :limit OFFSET :offset";
    }

    private static String where(ReportQuery q) {
        StringBuilder w = new StringBuilder("WHERE f.company_id = :company AND f.kind = :kind AND f.reversed_at IS NULL "
                + "AND f.posted_at >= :from AND f.posted_at < :to");
        if (q.counterpartyId() != null) {
            w.append(" AND f.counterparty_id = :counterparty");
        }
        if (q.productId() != null) {
            w.append(" AND f.product_id = :product");
        }
        return w.toString();
    }

    private static MapSqlParameterSource params(ReportQuery q, String kind, int limit, long offset) {
        return new MapSqlParameterSource().addValue("company", Caller.companyId()).addValue("kind", kind)
                .addValue("from", java.time.OffsetDateTime.ofInstant(q.fromInstant(), java.time.ZoneOffset.UTC))
                .addValue("to", java.time.OffsetDateTime.ofInstant(q.toInstant(), java.time.ZoneOffset.UTC))
                .addValue("counterparty", q.counterpartyId()).addValue("product", q.productId())
                .addValue("limit", limit).addValue("offset", offset);
    }

    /** Sums of the filtered set (a class, not a record: never a payload). {@code known} is null without cost rights. */
    private static final class Totals {
        private final long groups;
        private final long quantity;
        private final BigDecimal sum;
        private final BigDecimal known;

        private Totals(long groups, long quantity, BigDecimal sum, BigDecimal known) {
            this.groups = groups;
            this.quantity = quantity;
            this.sum = sum;
            this.known = known;
        }

        long groups() {
            return groups;
        }

        long quantity() {
            return quantity;
        }

        BigDecimal sum() {
            return sum;
        }

        BigDecimal known() {
            return known;
        }
    }

    private Totals totals(ReportQuery q, String kind, boolean cost) {
        String sql = "SELECT " + q.groupBy().countGroups + " AS groups, COALESCE(SUM(f.base_quantity), 0) AS qty, "
                + "COALESCE(SUM(f.amount_net), 0) AS amount, " + (cost ? "COALESCE(SUM(f.cost_net), 0)" : "NULL::numeric")
                + " AS cost FROM trade_line_facts f " + where(q);
        return jdbc.queryForObject(sql, params(q, kind, 0, 0), (rs, i) -> new Totals(rs.getLong("groups"),
                rs.getLong("qty"), money(rs.getBigDecimal("amount")), rs.getBigDecimal("cost")));
    }

    private static SalesTotals salesTotals(Totals t, boolean cost) {
        if (!cost) {
            return new SalesTotals(t.quantity(), t.sum(), null, null, null);
        }
        BigDecimal cogs = money(t.known());
        BigDecimal margin = t.sum().subtract(cogs);
        return new SalesTotals(t.quantity(), t.sum(), cogs, margin, marginPct(margin, t.sum()));
    }

    static BigDecimal marginPct(BigDecimal margin, BigDecimal revenue) {
        if (revenue.signum() == 0) {
            return null;
        }
        return margin.multiply(BigDecimal.valueOf(100)).divide(revenue, 2, RoundingMode.HALF_EVEN);
    }

    static BigDecimal average(BigDecimal amount, long quantity) {
        return quantity == 0 ? null : amount.divide(BigDecimal.valueOf(quantity), 4, RoundingMode.HALF_EVEN);
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2) : v;
    }

    private static int pages(long total, int size) {
        return (int) ((total + size - 1) / size);
    }

    private static void tooMany(int count) {
        if (count > MAX_CSV_ROWS) {
            throw new ValidationException(TRADE_REPORT_RANGE_INVALID,
                    "The export would exceed " + MAX_CSV_ROWS + " rows; narrow the range or the filters");
        }
    }

    private static void bounded(LocalDate date, String field) {
        if (date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE)) {
            throw new BadRequestException(field + " must be between 2000-01-01 and 2100-12-31");
        }
    }

    private static ValidationException rangeInvalid(String field, String message) {
        return new ValidationException(TRADE_REPORT_RANGE_INVALID, message,
                new ArrayList<>(List.of(new FieldViolation(field, TRADE_REPORT_RANGE_INVALID, message))));
    }
}
