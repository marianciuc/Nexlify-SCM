package com.marianciuc.nexifly.analytics.forecast.query;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.marianciuc.nexifly.analytics.forecast.domain.ReceiptLine;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.RunView;
import com.marianciuc.nexifly.commons.time.NexlifyTime;

/**
 * SQL of the forecast. Every statement filters by the company it is given (the caller takes it from
 * {@code TenantContext} or the nightly job's list). Weeks are Warsaw weeks computed in SQL; the marketplace channel is
 * {@code order_line_facts ⋈ order_facts} of this seller with UUID offer ids (= inventory product ids), live orders only.
 */
@Repository
public class ForecastDao {

    /** A marketplace offer id that can be an inventory product id. */
    private static final String UUID_RE = "'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'";

    /** Live marketplace demand lines of :company: product_id (UUID offer id), at (submitted_at), qty. */
    private static final String MARKET_LINES = """
            SELECT CASE WHEN l.offer_id ~* %s THEN l.offer_id::uuid END AS product_id,
                   o.submitted_at AS at, l.quantity AS qty
            FROM order_line_facts l JOIN order_facts o ON o.order_id = l.order_id
            WHERE o.seller_company_id = :company AND o.submitted_at IS NOT NULL AND o.cancelled_at IS NULL
              AND COALESCE(o.status, '') NOT IN ('CANCELLED', 'REJECTED') AND l.offer_id ~* %s
            """.formatted(UUID_RE, UUID_RE);

    /** {@link #MARKET_LINES} with the money columns of the line (revenue and cost of goods). */
    private static final String MARKET_COSTS = """
            SELECT CASE WHEN l.offer_id ~* %s THEN l.offer_id::uuid END AS product_id,
                   o.submitted_at AS at, l.quantity AS qty, l.line_net AS line_net, l.cogs_net AS cogs_net
            FROM order_line_facts l JOIN order_facts o ON o.order_id = l.order_id
            WHERE o.seller_company_id = :company AND o.submitted_at IS NOT NULL AND o.cancelled_at IS NULL
              AND COALESCE(o.status, '') NOT IN ('CANCELLED', 'REJECTED') AND l.offer_id ~* %s
            """.formatted(UUID_RE, UUID_RE);

    private static final String WEEK = "(date_trunc('week', %s AT TIME ZONE 'Europe/Warsaw'))::date";

    private final NamedParameterJdbcTemplate jdbc;

    public ForecastDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A PZ line of a purchase order with the product it received. */
    public record ProductReceipt(UUID productId, UUID warehouseId, int quantity, ReceiptLine line) {
    }

    /** A stored result with its run. */
    public record LatestResult(UUID runId, Instant finishedAt, ResultRow row) {
    }

    // ------------------------------------------------------------------------------------------------ demand

    /**
     * Weekly demand {@code [direct, market]} per product and Warsaw week (Monday), weeks {@code fromWeek…toWeek}
     * inclusive; weeks without demand are absent.
     */
    public Map<UUID, Map<LocalDate, double[]>> weeklyDemand(UUID companyId, Set<UUID> productIds, LocalDate fromWeek,
                                                            LocalDate toWeek) {
        Map<UUID, Map<LocalDate, double[]>> out = new HashMap<>();
        if (productIds.isEmpty()) {
            return out;
        }
        MapSqlParameterSource p = window(companyId, fromWeek, toWeek).addValue("ids", productIds);
        jdbc.query("""
                SELECT product_id, %s AS week, SUM(quantity) AS qty
                FROM direct_sale_lines
                WHERE company_id = :company AND reversed_at IS NULL AND posted_at >= :from AND posted_at < :to
                  AND quantity IS NOT NULL AND product_id IN (:ids)
                GROUP BY 1, 2""".formatted(WEEK.formatted("posted_at")), p, rs -> {
            add(out, rs, 0);
        });
        jdbc.query("""
                SELECT m.product_id, %s AS week, SUM(m.qty) AS qty
                FROM (%s) m
                WHERE m.at >= :from AND m.at < :to AND m.product_id IN (:ids)
                GROUP BY 1, 2""".formatted(WEEK.formatted("m.at"), MARKET_LINES), p, rs -> {
            add(out, rs, 1);
        });
        return out;
    }

    private static void add(Map<UUID, Map<LocalDate, double[]>> out, ResultSet rs, int channel) throws SQLException {
        UUID product = rs.getObject("product_id", UUID.class);
        LocalDate week = rs.getObject("week", LocalDate.class);
        out.computeIfAbsent(product, k -> new TreeMap<>()).computeIfAbsent(week, k -> new double[2])[channel] +=
                rs.getDouble("qty");
    }

    /** Last sale per product over both channels (live lines and orders, any time). */
    public Map<UUID, Instant> lastSale(UUID companyId) {
        Map<UUID, Instant> out = new HashMap<>();
        jdbc.query("""
                SELECT product_id, MAX(at) AS last_at FROM (
                    SELECT product_id, posted_at AS at FROM direct_sale_lines
                    WHERE company_id = :company AND reversed_at IS NULL AND posted_at IS NOT NULL
                    UNION ALL
                    SELECT product_id, at FROM (%s) m
                ) x GROUP BY product_id""".formatted(MARKET_LINES),
                new MapSqlParameterSource("company", companyId),
                rs -> {
                    out.put(rs.getObject("product_id", UUID.class), rs.getTimestamp("last_at").toInstant());
                });
        return out;
    }

    /**
     * {@code [purchased, sold]} per product over weeks {@code fromWeek…toWeek}: purchased = live PZ lines of purchase
     * orders, sold = live direct lines + live marketplace orders.
     */
    public Map<UUID, int[]> purchasedAndSold26(UUID companyId, LocalDate fromWeek, LocalDate toWeek) {
        Map<UUID, int[]> out = new HashMap<>();
        jdbc.query("""
                SELECT product_id, ROUND(SUM(p))::int AS purchased, ROUND(SUM(s))::int AS sold FROM (
                    SELECT product_id, quantity AS p, 0 AS s FROM direct_purchase_lines
                    WHERE company_id = :company AND reversed_at IS NULL AND purchase_order_id IS NOT NULL
                      AND posted_at >= :from AND posted_at < :to AND quantity IS NOT NULL
                    UNION ALL
                    SELECT product_id, 0, quantity FROM direct_sale_lines
                    WHERE company_id = :company AND reversed_at IS NULL AND posted_at >= :from AND posted_at < :to
                      AND quantity IS NOT NULL
                    UNION ALL
                    SELECT product_id, 0, qty FROM (%s) m WHERE m.at >= :from AND m.at < :to
                ) x GROUP BY product_id""".formatted(MARKET_LINES), window(companyId, fromWeek, toWeek), rs -> {
            out.put(rs.getObject("product_id", UUID.class), new int[] {rs.getInt("purchased"), rs.getInt("sold")});
        });
        return out;
    }

    /** PZ lines of purchase orders posted since {@code since} (Warsaw day), reversed ones flagged. */
    public List<ProductReceipt> receipts(UUID companyId, LocalDate since) {
        return jdbc.query("""
                SELECT product_id, warehouse_id, quantity, document_id, document_number, purchase_order_id,
                       purchase_order_number, supplier_id, supplier_name, order_date, sent_at, posted_at,
                       reversed_at IS NOT NULL AS reversed
                FROM direct_purchase_lines
                WHERE company_id = :company AND purchase_order_id IS NOT NULL AND posted_at >= :from
                ORDER BY posted_at, document_id, product_id""",
                new MapSqlParameterSource("company", companyId).addValue("from", start(since)),
                (rs, n) -> new ProductReceipt(rs.getObject("product_id", UUID.class),
                        rs.getObject("warehouse_id", UUID.class), rs.getInt("quantity"),
                        new ReceiptLine(rs.getObject("document_id", UUID.class), rs.getString("document_number"),
                                rs.getObject("purchase_order_id", UUID.class), rs.getString("purchase_order_number"),
                                rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                                rs.getObject("order_date", LocalDate.class), instant(rs, "sent_at"),
                                instant(rs, "posted_at"), rs.getBoolean("reversed"))));
    }

    /** Products that had a stored day with {@code available = 0} since {@code since}. */
    public Set<UUID> productsWithZeroAvailableDay(UUID companyId, LocalDate since) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT product_id FROM stock_snapshots
                WHERE company_id = :company AND snapshot_date >= :since AND available = 0""",
                new MapSqlParameterSource("company", companyId).addValue("since", since), UUID.class));
    }

    // ------------------------------------------------------------------------------------------------ runs

    /** Serialises runs of one company until the end of the current transaction (plan decision 8). */
    public void lockCompany(UUID companyId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('forecast:' || :company, 0))",
                new MapSqlParameterSource("company", companyId.toString()), rs -> {
                });
    }

    /** Start of the latest MANUAL or SETTINGS run of any status, if any. */
    public Optional<Instant> lastLimitedRunStart(UUID companyId) {
        return jdbc.query("""
                SELECT max(started_at) AS at FROM forecast_runs
                WHERE company_id = :company AND trigger IN ('MANUAL', 'SETTINGS')""",
                new MapSqlParameterSource("company", companyId), (rs, n) -> instant(rs, "at"))
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** Start of the latest PRODUCT run of one product, any status. */
    public Optional<Instant> lastProductRunStart(UUID companyId, UUID productId) {
        return jdbc.query("""
                SELECT max(started_at) AS at FROM forecast_runs
                WHERE company_id = :company AND trigger = 'PRODUCT' AND scope_product_id = :product""",
                new MapSqlParameterSource("company", companyId).addValue("product", productId),
                (rs, n) -> instant(rs, "at")).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    public void insertRun(UUID id, UUID companyId, String trigger, UUID scopeProductId, Instant startedAt,
                          LocalDate asOfWeek, String settingsJson, UUID requestedById, String requestedByEmail) {
        jdbc.update("""
                INSERT INTO forecast_runs (id, company_id, trigger, scope_product_id, status, started_at, as_of_week,
                                           settings, requested_by_id, requested_by_email)
                VALUES (:id, :company, :trigger, :scope, 'RUNNING', :started, :asOf, CAST(:settings AS jsonb),
                        :byId, :byEmail)""", new MapSqlParameterSource("id", id).addValue("company", companyId)
                .addValue("trigger", trigger).addValue("scope", scopeProductId)
                .addValue("started", Timestamp.from(startedAt)).addValue("asOf", asOfWeek)
                .addValue("settings", settingsJson).addValue("byId", requestedById)
                .addValue("byEmail", requestedByEmail));
    }

    public void finishRun(UUID id, Instant finishedAt, Instant snapshotAt, int products) {
        jdbc.update("""
                UPDATE forecast_runs SET status = 'OK', finished_at = :finished, snapshot_at = :snapshot,
                                         products = :products
                WHERE id = :id""", new MapSqlParameterSource("id", id)
                .addValue("finished", Timestamp.from(finishedAt))
                .addValue("snapshot", snapshotAt == null ? null : Timestamp.from(snapshotAt))
                .addValue("products", products));
    }

    public void failRun(UUID id, Instant finishedAt, String error) {
        jdbc.update("UPDATE forecast_runs SET status = 'FAILED', finished_at = :finished, error = :error WHERE id = :id",
                new MapSqlParameterSource("id", id).addValue("finished", Timestamp.from(finishedAt))
                        .addValue("error", error));
    }

    /**
     * Closes RUNNING runs of the company started before {@code staleBefore} (a crashed or killed run) as FAILED with
     * error {@code STALE}; call under the company lock.
     */
    public int closeStaleRuns(UUID companyId, Instant staleBefore, Instant now) {
        return jdbc.update("""
                UPDATE forecast_runs SET status = 'FAILED', finished_at = :now, error = 'STALE'
                WHERE company_id = :company AND status = 'RUNNING' AND started_at < :staleBefore""",
                new MapSqlParameterSource("company", companyId).addValue("now", Timestamp.from(now))
                        .addValue("staleBefore", Timestamp.from(staleBefore)));
    }

    /** A RUNNING row started before {@code staleBefore} is reported as FAILED / STALE even before it is closed. */
    private static final String RUN_COLUMNS = """
            SELECT id, trigger, started_at, finished_at, as_of_week, products, requested_by_email,
                   CASE WHEN status = 'RUNNING' AND started_at < :staleBefore THEN 'FAILED' ELSE status END AS status,
                   CASE WHEN status = 'RUNNING' AND started_at < :staleBefore THEN 'STALE' ELSE error END AS error
            FROM forecast_runs""";

    public Optional<RunView> run(UUID companyId, UUID id, Instant staleBefore) {
        return jdbc.query(RUN_COLUMNS + " WHERE company_id = :company AND id = :id",
                new MapSqlParameterSource("company", companyId).addValue("id", id)
                        .addValue("staleBefore", Timestamp.from(staleBefore)), ForecastDao::runView)
                .stream().findFirst();
    }

    /** Latest runs first. */
    public List<RunView> runs(UUID companyId, int limit, Instant staleBefore) {
        return jdbc.query(RUN_COLUMNS + " WHERE company_id = :company ORDER BY started_at DESC, id LIMIT :limit",
                new MapSqlParameterSource("company", companyId).addValue("limit", limit)
                        .addValue("staleBefore", Timestamp.from(staleBefore)), ForecastDao::runView);
    }

    private static RunView runView(ResultSet rs, int n) throws SQLException {
        Instant finished = instant(rs, "finished_at");
        return new RunView(rs.getString("id"), rs.getString("trigger"), rs.getString("status"),
                instant(rs, "started_at").toString(), finished == null ? null : finished.toString(),
                rs.getObject("as_of_week", LocalDate.class).toString(), rs.getInt("products"),
                rs.getString("requested_by_email"), rs.getString("error"));
    }

    // ------------------------------------------------------------------------------------------------ results

    public void insertResults(UUID runId, List<ResultRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        MapSqlParameterSource[] batch = rows.stream().map(r -> params(runId, r)).toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("""
                INSERT INTO forecast_results (run_id, company_id, product_id, status, demand_class, method, alpha,
                    history_weeks, velocity_4w, velocity_13w, velocity_52w, last_sale_at, forecast_weekly, forecast,
                    backtest, candidates, seasonal_indices, wape, bias, mase, baseline_wape, sigma_e, lead_time_days,
                    lead_time_sd_days, lead_time_source, lead_time_obs, supplier_id, supplier_name, dlt,
                    safety_stock, reorder_point, order_up_to, available, on_order, suggested_qty, cover_weeks,
                    excess_qty, excess_value, current_rop_total, purchased_26w, sold_26w, purchase_verdict, calc)
                VALUES (:run, :company, :product, :status, :demandClass, :method, :alpha, :historyWeeks, :v4, :v13,
                    :v52, :lastSale, :forecastWeekly, CAST(:forecast AS jsonb), CAST(:backtest AS jsonb),
                    CAST(:candidates AS jsonb), CAST(:seasonal AS jsonb), :wape, :bias, :mase, :baselineWape,
                    :sigmaE, :lead, :leadSd, :leadSource, :leadObs, :supplierId, :supplierName, :dlt, :ss, :rop,
                    :orderUpTo, :available, :onOrder, :suggested, :cover, :excessQty, :excessValue, :currentRop,
                    :purchased, :sold, :verdict, CAST(:calc AS jsonb))""", batch);
    }

    private static MapSqlParameterSource params(UUID runId, ResultRow r) {
        return new MapSqlParameterSource("run", runId).addValue("company", r.companyId())
                .addValue("product", r.productId()).addValue("status", r.status())
                .addValue("demandClass", r.demandClass()).addValue("method", r.method())
                .addValue("alpha", r.alpha()).addValue("historyWeeks", r.historyWeeks())
                .addValue("v4", r.velocity4w()).addValue("v13", r.velocity13w()).addValue("v52", r.velocity52w())
                .addValue("lastSale", r.lastSaleAt() == null ? null : Timestamp.from(r.lastSaleAt()))
                .addValue("forecastWeekly", r.forecastWeekly()).addValue("forecast", r.forecast())
                .addValue("backtest", r.backtest()).addValue("candidates", r.candidates())
                .addValue("seasonal", r.seasonalIndices()).addValue("wape", r.wape()).addValue("bias", r.bias())
                .addValue("mase", r.mase()).addValue("baselineWape", r.baselineWape())
                .addValue("sigmaE", r.sigmaE()).addValue("lead", r.leadTimeDays())
                .addValue("leadSd", r.leadTimeSdDays()).addValue("leadSource", r.leadTimeSource())
                .addValue("leadObs", r.leadTimeObs()).addValue("supplierId", r.supplierId())
                .addValue("supplierName", r.supplierName()).addValue("dlt", r.dlt())
                .addValue("ss", r.safetyStock()).addValue("rop", r.reorderPoint())
                .addValue("orderUpTo", r.orderUpTo()).addValue("available", r.available())
                .addValue("onOrder", r.onOrder()).addValue("suggested", r.suggestedQty())
                .addValue("cover", r.coverWeeks()).addValue("excessQty", r.excessQty())
                .addValue("excessValue", r.excessValue()).addValue("currentRop", r.currentRopTotal())
                .addValue("purchased", r.purchased26w()).addValue("sold", r.sold26w())
                .addValue("verdict", r.purchaseVerdict()).addValue("calc", r.calc());
    }

    private static final String LATEST = """
            SELECT DISTINCT ON (r.product_id) r.*, fr.finished_at AS run_finished_at
            FROM forecast_results r JOIN forecast_runs fr ON fr.id = r.run_id
            WHERE r.company_id = :company AND fr.company_id = :company AND fr.status = 'OK' %s
            ORDER BY r.product_id, fr.finished_at DESC, fr.started_at DESC""";

    /**
     * The latest result of every product that is in the latest OK full run (MANUAL, SETTINGS, NIGHTLY), spec §5.3: a
     * product absent from that run's snapshot is not listed whatever older runs say; a newer PRODUCT run only
     * overrides a product the full run holds.
     */
    public List<LatestResult> latestResults(UUID companyId) {
        return jdbc.query(LATEST.formatted("""
                AND r.product_id IN (
                    SELECT lr.product_id FROM forecast_results lr WHERE lr.run_id = (
                        SELECT id FROM forecast_runs WHERE company_id = :company AND status = 'OK'
                          AND trigger <> 'PRODUCT' ORDER BY finished_at DESC, started_at DESC LIMIT 1))"""),
                new MapSqlParameterSource("company", companyId), ForecastDao::latest);
    }

    public Optional<LatestResult> latestResult(UUID companyId, UUID productId) {
        return jdbc.query(LATEST.formatted("AND r.product_id = :product"),
                new MapSqlParameterSource("company", companyId).addValue("product", productId), ForecastDao::latest)
                .stream().findFirst();
    }

    private static LatestResult latest(ResultSet rs, int n) throws SQLException {
        ResultRow row = new ResultRow(rs.getObject("company_id", UUID.class), rs.getObject("product_id", UUID.class),
                rs.getString("status"), rs.getString("demand_class"), rs.getString("method"), dbl(rs, "alpha"),
                rs.getInt("history_weeks"), dbl(rs, "velocity_4w"), dbl(rs, "velocity_13w"),
                dbl(rs, "velocity_52w"), instant(rs, "last_sale_at"), dbl(rs, "forecast_weekly"),
                rs.getString("forecast"), rs.getString("backtest"), rs.getString("candidates"),
                rs.getString("seasonal_indices"), dbl(rs, "wape"), dbl(rs, "bias"), dbl(rs, "mase"),
                dbl(rs, "baseline_wape"), dbl(rs, "sigma_e"), dbl(rs, "lead_time_days"),
                dbl(rs, "lead_time_sd_days"), rs.getString("lead_time_source"), integer(rs, "lead_time_obs"),
                rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"), dbl(rs, "dlt"),
                dbl(rs, "safety_stock"), integer(rs, "reorder_point"), integer(rs, "order_up_to"),
                integer(rs, "available"), integer(rs, "on_order"), integer(rs, "suggested_qty"),
                dbl(rs, "cover_weeks"), integer(rs, "excess_qty"), rs.getBigDecimal("excess_value"),
                integer(rs, "current_rop_total"), integer(rs, "purchased_26w"), integer(rs, "sold_26w"),
                rs.getString("purchase_verdict"), rs.getString("calc"));
        return new LatestResult(rs.getObject("run_id", UUID.class), instant(rs, "run_finished_at"), row);
    }

    // ------------------------------------------------------------------------------------------------ read side

    /** Identity of a product as last seen in an inventory snapshot. */
    public record ProductDim(UUID productId, String sku, String name, String unit) {
    }

    /** One result of a product in one run, for the history table of the product screen. */
    public record ResultOfRun(UUID runId, Instant finishedAt, String trigger, String requestedByEmail, String method,
                              Double forecastWeekly, Integer reorderPoint, Double wape) {
    }

    /** One {@code forecast_audit} row; {@code details} is JSON text. */
    public record AuditRow(long id, Instant at, String actorEmail, String action, UUID productId, String details) {
    }

    public Map<UUID, ProductDim> productDims(UUID companyId) {
        Map<UUID, ProductDim> out = new HashMap<>();
        jdbc.query("SELECT product_id, sku, name, base_unit FROM product_dim WHERE company_id = :company",
                new MapSqlParameterSource("company", companyId), rs -> {
                    UUID id = rs.getObject("product_id", UUID.class);
                    out.put(id, new ProductDim(id, rs.getString("sku"), rs.getString("name"),
                            rs.getString("base_unit")));
                });
        return out;
    }

    /** Warehouse of each product's latest live PZ (any PZ line, purchase order or not). */
    public Map<UUID, UUID> lastReceiptWarehouses(UUID companyId) {
        Map<UUID, UUID> out = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (product_id) product_id, warehouse_id FROM direct_purchase_lines
                WHERE company_id = :company AND reversed_at IS NULL AND posted_at IS NOT NULL
                  AND warehouse_id IS NOT NULL
                ORDER BY product_id, posted_at DESC, document_id""", new MapSqlParameterSource("company", companyId),
                rs -> {
                    out.put(rs.getObject("product_id", UUID.class), rs.getObject("warehouse_id", UUID.class));
                });
        return out;
    }

    /**
     * The run the screens name: the latest OK run that covered the whole company; only when there is none, the latest
     * OK PRODUCT run.
     */
    public Optional<RunView> latestOkRun(UUID companyId, Instant staleBefore) {
        return jdbc.query(RUN_COLUMNS + """
                 WHERE company_id = :company AND status = 'OK'
                ORDER BY (trigger = 'PRODUCT'), finished_at DESC, started_at DESC LIMIT 1""",
                new MapSqlParameterSource("company", companyId).addValue("staleBefore", Timestamp.from(staleBefore)),
                ForecastDao::runView).stream().findFirst();
    }

    /** The settings JSON a run of the company ran with. */
    public Optional<String> runSettings(UUID companyId, UUID runId) {
        return jdbc.query("SELECT settings::text AS settings FROM forecast_runs WHERE company_id = :company AND id = :id",
                new MapSqlParameterSource("company", companyId).addValue("id", runId),
                (rs, n) -> rs.getString("settings")).stream().findFirst();
    }

    /** The product's results in OK runs, latest first. */
    public List<ResultOfRun> resultsOfProduct(UUID companyId, UUID productId, int limit) {
        return jdbc.query("""
                SELECT r.run_id, fr.finished_at, fr.trigger, fr.requested_by_email, r.method, r.forecast_weekly,
                       r.reorder_point, r.wape
                FROM forecast_results r JOIN forecast_runs fr ON fr.id = r.run_id
                WHERE r.company_id = :company AND fr.company_id = :company AND fr.status = 'OK'
                  AND r.product_id = :product
                ORDER BY fr.finished_at DESC, fr.started_at DESC, fr.id LIMIT :limit""",
                new MapSqlParameterSource("company", companyId).addValue("product", productId)
                        .addValue("limit", limit),
                (rs, n) -> new ResultOfRun(rs.getObject("run_id", UUID.class), instant(rs, "finished_at"),
                        rs.getString("trigger"), rs.getString("requested_by_email"), rs.getString("method"),
                        dbl(rs, "forecast_weekly"), integer(rs, "reorder_point"), dbl(rs, "wape")));
    }

    /** Audit entries of the company, newest first; {@code productId} null = all. */
    public List<AuditRow> audit(UUID companyId, UUID productId, int limit) {
        return jdbc.query("""
                SELECT id, at, actor_email, action, product_id, details::text AS details FROM forecast_audit
                WHERE company_id = :company AND (CAST(:product AS uuid) IS NULL OR product_id = :product)
                ORDER BY at DESC, id DESC LIMIT :limit""",
                new MapSqlParameterSource("company", companyId).addValue("product", productId)
                        .addValue("limit", limit),
                (rs, n) -> new AuditRow(rs.getLong("id"), instant(rs, "at"), rs.getString("actor_email"),
                        rs.getString("action"), rs.getObject("product_id", UUID.class), rs.getString("details")));
    }

    // ------------------------------------------------------------------------------------------------ every plan (§7.3)

    /** A live PZ line of a purchase order with a positive quantity and an amount: one price observation. */
    public record PriceLine(UUID productId, UUID supplierId, String supplierName, UUID documentId,
                            String documentNumber, UUID purchaseOrderId, String purchaseOrderNumber, Instant postedAt,
                            int quantity, BigDecimal amountNet) {
    }

    /** First live PZ of a purchase order and the date it was sent (else ordered). */
    public record OrderStart(Instant firstPostedAt, Instant sentAt, LocalDate orderDate) {
    }

    /** Sums of one product and channel; {@code costedRevenue} is the revenue of the lines that have a cost. */
    public record CostAgg(UUID productId, double qty, BigDecimal revenue, BigDecimal costedRevenue, BigDecimal cost,
                          int withoutCost) {
    }

    /**
     * Price observations in {@code [from, toExclusive)}, oldest first; {@code supplierId} and {@code productId}
     * null = all.
     */
    public List<PriceLine> priceLines(UUID companyId, Instant from, Instant toExclusive, UUID supplierId,
                                      UUID productId) {
        return jdbc.query("""
                SELECT product_id, supplier_id, supplier_name, document_id, document_number, purchase_order_id,
                       purchase_order_number, posted_at, quantity, amount_net
                FROM direct_purchase_lines
                WHERE company_id = :company AND reversed_at IS NULL AND purchase_order_id IS NOT NULL
                  AND posted_at >= :from AND posted_at < :to AND quantity > 0 AND amount_net IS NOT NULL
                  AND (CAST(:supplier AS uuid) IS NULL OR supplier_id = :supplier)
                  AND (CAST(:product AS uuid) IS NULL OR product_id = :product)
                ORDER BY posted_at, document_id, product_id""",
                new MapSqlParameterSource("company", companyId).addValue("from", Timestamp.from(from))
                        .addValue("to", Timestamp.from(toExclusive)).addValue("supplier", supplierId)
                        .addValue("product", productId),
                (rs, n) -> new PriceLine(rs.getObject("product_id", UUID.class),
                        rs.getObject("supplier_id", UUID.class), rs.getString("supplier_name"),
                        rs.getObject("document_id", UUID.class), rs.getString("document_number"),
                        rs.getObject("purchase_order_id", UUID.class), rs.getString("purchase_order_number"),
                        instant(rs, "posted_at"), rs.getInt("quantity"), rs.getBigDecimal("amount_net")));
    }

    /** The first live PZ of each given purchase order (any product). */
    public Map<UUID, OrderStart> orderStarts(UUID companyId, Set<UUID> orderIds) {
        Map<UUID, OrderStart> out = new HashMap<>();
        if (orderIds.isEmpty()) {
            return out;
        }
        jdbc.query("""
                SELECT purchase_order_id, MIN(posted_at) AS first_at, MIN(sent_at) AS sent_at,
                       MIN(order_date) AS order_date
                FROM direct_purchase_lines
                WHERE company_id = :company AND reversed_at IS NULL AND posted_at IS NOT NULL
                  AND purchase_order_id IN (:orders)
                GROUP BY purchase_order_id""",
                new MapSqlParameterSource("company", companyId).addValue("orders", orderIds), rs -> {
                    out.put(rs.getObject("purchase_order_id", UUID.class), new OrderStart(instant(rs, "first_at"),
                            instant(rs, "sent_at"), rs.getObject("order_date", LocalDate.class)));
                });
        return out;
    }

    /** First live PZ per product (any PZ line, purchase order or not). */
    public Map<UUID, Instant> firstReceipts(UUID companyId) {
        Map<UUID, Instant> out = new HashMap<>();
        jdbc.query("""
                SELECT product_id, MIN(posted_at) AS first_at FROM direct_purchase_lines
                WHERE company_id = :company AND reversed_at IS NULL AND posted_at IS NOT NULL
                GROUP BY product_id""", new MapSqlParameterSource("company", companyId), rs -> {
            out.put(rs.getObject("product_id", UUID.class), instant(rs, "first_at"));
        });
        return out;
    }

    /** Last live sale of one product over both channels. */
    public Optional<Instant> lastSaleOf(UUID companyId, UUID productId) {
        return jdbc.query("""
                SELECT MAX(at) AS last_at FROM (
                    SELECT posted_at AS at FROM direct_sale_lines
                    WHERE company_id = :company AND reversed_at IS NULL AND posted_at IS NOT NULL
                      AND product_id = :product
                    UNION ALL
                    SELECT at FROM (%s) m WHERE m.product_id = :product
                ) x""".formatted(MARKET_LINES),
                new MapSqlParameterSource("company", companyId).addValue("product", productId),
                (rs, n) -> instant(rs, "last_at")).stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** Net revenue of one product over both channels in {@code [from, toExclusive)}. */
    public BigDecimal revenueOf(UUID companyId, UUID productId, Instant from, Instant toExclusive) {
        MapSqlParameterSource p = new MapSqlParameterSource("company", companyId).addValue("product", productId)
                .addValue("from", Timestamp.from(from)).addValue("to", Timestamp.from(toExclusive));
        BigDecimal direct = jdbc.queryForObject("""
                SELECT COALESCE(SUM(revenue_net), 0) FROM direct_sale_lines
                WHERE company_id = :company AND reversed_at IS NULL AND product_id = :product
                  AND posted_at >= :from AND posted_at < :to""", p, BigDecimal.class);
        BigDecimal market = jdbc.queryForObject("""
                SELECT COALESCE(SUM(m.line_net), 0) FROM (%s) m
                WHERE m.product_id = :product AND m.at >= :from AND m.at < :to""".formatted(MARKET_COSTS), p,
                BigDecimal.class);
        return direct.add(market);
    }

    /** Whether the company has any trace of the product: identity, a sale, a PZ or a marketplace line. */
    public boolean productKnown(UUID companyId, UUID productId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM product_dim WHERE company_id = :company AND product_id = :product)
                    OR EXISTS (SELECT 1 FROM direct_sale_lines WHERE company_id = :company AND product_id = :product)
                    OR EXISTS (SELECT 1 FROM direct_purchase_lines
                               WHERE company_id = :company AND product_id = :product)
                    OR EXISTS (SELECT 1 FROM (%s) m WHERE m.product_id = :product)""".formatted(MARKET_LINES),
                new MapSqlParameterSource("company", companyId).addValue("product", productId), Boolean.class));
    }

    /** Direct-sale sums per product over {@code [from, toExclusive)} (live WZ lines). */
    public List<CostAgg> directCosts(UUID companyId, Instant from, Instant toExclusive) {
        return jdbc.query("""
                SELECT product_id, COALESCE(SUM(quantity), 0) AS qty, COALESCE(SUM(revenue_net), 0) AS revenue,
                       COALESCE(SUM(revenue_net) FILTER (WHERE cost_net IS NOT NULL), 0) AS costed_revenue,
                       COALESCE(SUM(cost_net), 0) AS cost, COUNT(*) FILTER (WHERE cost_net IS NULL) AS without_cost
                FROM direct_sale_lines
                WHERE company_id = :company AND reversed_at IS NULL AND posted_at >= :from AND posted_at < :to
                GROUP BY product_id""", costWindow(companyId, from, toExclusive), ForecastDao::costAgg);
    }

    /** Marketplace sums per product (UUID offer ids) over live orders of this seller. */
    public List<CostAgg> marketCosts(UUID companyId, Instant from, Instant toExclusive) {
        return jdbc.query("""
                SELECT m.product_id, COALESCE(SUM(m.qty), 0) AS qty, COALESCE(SUM(m.line_net), 0) AS revenue,
                       COALESCE(SUM(m.line_net) FILTER (WHERE m.cogs_net IS NOT NULL), 0) AS costed_revenue,
                       COALESCE(SUM(m.cogs_net), 0) AS cost, COUNT(*) FILTER (WHERE m.cogs_net IS NULL) AS without_cost
                FROM (%s) m WHERE m.at >= :from AND m.at < :to
                GROUP BY m.product_id""".formatted(MARKET_COSTS), costWindow(companyId, from, toExclusive),
                ForecastDao::costAgg);
    }

    private static MapSqlParameterSource costWindow(UUID companyId, Instant from, Instant toExclusive) {
        return new MapSqlParameterSource("company", companyId).addValue("from", Timestamp.from(from))
                .addValue("to", Timestamp.from(toExclusive));
    }

    private static CostAgg costAgg(ResultSet rs, int n) throws SQLException {
        return new CostAgg(rs.getObject("product_id", UUID.class), rs.getDouble("qty"),
                rs.getBigDecimal("revenue"), rs.getBigDecimal("costed_revenue"), rs.getBigDecimal("cost"),
                rs.getInt("without_cost"));
    }

    // ------------------------------------------------------------------------------------------------ nightly job

    /** Companies with a live direct sale, a live PZ or a marketplace order as seller since {@code since}. */
    public Set<UUID> companiesWithActivity(Instant since) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT company_id FROM direct_sale_lines
                WHERE company_id IS NOT NULL AND reversed_at IS NULL AND posted_at >= :since
                UNION
                SELECT company_id FROM direct_purchase_lines
                WHERE company_id IS NOT NULL AND reversed_at IS NULL AND posted_at >= :since
                UNION
                SELECT seller_company_id FROM order_facts
                WHERE seller_company_id IS NOT NULL AND submitted_at >= :since""",
                new MapSqlParameterSource("since", Timestamp.from(since)), UUID.class));
    }

    /** Deletes runs started before {@code before}; their results cascade. */
    public int deleteRunsStartedBefore(Instant before) {
        return jdbc.update("DELETE FROM forecast_runs WHERE started_at < :before",
                new MapSqlParameterSource("before", Timestamp.from(before)));
    }

    public int deleteSnapshotsBefore(LocalDate before) {
        return jdbc.update("DELETE FROM stock_snapshots WHERE snapshot_date < :before",
                new MapSqlParameterSource("before", before));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static MapSqlParameterSource window(UUID companyId, LocalDate fromWeek, LocalDate toWeek) {
        return new MapSqlParameterSource("company", companyId).addValue("from", start(fromWeek))
                .addValue("to", start(toWeek.plusWeeks(1)));
    }

    private static Timestamp start(LocalDate day) {
        return Timestamp.from(day.atStartOfDay(NexlifyTime.ZONE).toInstant());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Double dbl(ResultSet rs, String column) throws SQLException {
        BigDecimal v = rs.getBigDecimal(column);
        return v == null ? null : v.doubleValue();
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, Integer.class);
    }
}
