package com.marianciuc.nexifly.analytics.query;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read access to the analytics facts. All filters are bind parameters (A05). */
@Repository
public class FactsDao {

    private static final String ORDER_SELECT = """
            SELECT o.*, COALESCE(s.pickup_failures, 0) AS pickup_failures, COALESCE(s.pickups, 0) AS pickups
            FROM order_facts o
            LEFT JOIN (SELECT order_id, SUM(pickup_failures) AS pickup_failures, COUNT(*) AS pickups
                       FROM shipment_facts GROUP BY order_id) s ON s.order_id = o.order_id
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final UUID platformCompanyId;

    @org.springframework.beans.factory.annotation.Autowired
    public FactsDao(NamedParameterJdbcTemplate jdbc,
                    @org.springframework.beans.factory.annotation.Value("${nexlify.analytics.platform-company-id:00000000-0000-0000-0000-000000000001}")
                    UUID platformCompanyId) {
        this.jdbc = jdbc;
        this.platformCompanyId = platformCompanyId;
    }

    public FactsDao(NamedParameterJdbcTemplate jdbc) {
        this(jdbc, UUID.fromString("00000000-0000-0000-0000-000000000001"));
    }

    public List<OrderRow> ordersByBuyer(UUID buyer, Instant from, Instant to) {
        return jdbc.query(ORDER_SELECT + " WHERE o.buyer_company_id = :c AND o.submitted_at >= :from AND o.submitted_at < :to",
                range(from, to).addValue("c", buyer), ORDER_MAPPER);
    }

    public List<OrderRow> ordersBySeller(UUID seller, Instant from, Instant to) {
        return jdbc.query(ORDER_SELECT + " WHERE o.seller_company_id = :c AND o.submitted_at >= :from AND o.submitted_at < :to",
                range(from, to).addValue("c", seller), ORDER_MAPPER);
    }

    public List<OrderRow> ordersSubmitted(Instant from, Instant to) {
        return jdbc.query(ORDER_SELECT + " WHERE o.submitted_at >= :from AND o.submitted_at < :to", range(from, to), ORDER_MAPPER);
    }

    public List<LineRow> lines(Collection<UUID> orderIds) {
        if (orderIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT * FROM order_line_facts WHERE order_id IN (:ids) ORDER BY order_id, line_key",
                new MapSqlParameterSource("ids", orderIds), LINE_MAPPER);
    }

    public Instant firstSellerOrder(UUID seller) {
        return jdbc.queryForObject("SELECT MIN(submitted_at) FROM order_facts WHERE seller_company_id = :c",
                new MapSqlParameterSource("c", seller), (rs, i) -> instant(rs, "min"));
    }

    public record Company(UUID id, String name, String nip, String capabilities, String kybRisk, Instant registeredAt,
                          Instant verifiedAt, boolean blocked) {

        public boolean has(String capability) {
            return capabilities != null && List.of(capabilities.split(",")).contains(capability);
        }
    }

    public List<Company> companies() {
        return jdbc.query("SELECT * FROM company_dim ORDER BY name", new MapSqlParameterSource(), (rs, i) -> new Company(
                rs.getObject("company_id", UUID.class), rs.getString("name"), rs.getString("nip"),
                rs.getString("capabilities"), rs.getString("kyb_risk"), instant(rs, "registered_at"),
                instant(rs, "verified_at"), rs.getBoolean("blocked")));
    }

    public Map<UUID, String> companyNames() {
        Map<UUID, String> names = new HashMap<>();
        for (Company c : companies()) {
            if (c.name() != null) {
                names.put(c.id(), c.name());
            }
        }
        return names;
    }

    public long companiesRegistered(Instant from, Instant to) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM company_dim WHERE registered_at >= :from AND registered_at < :to",
                range(from, to), Long.class);
        return n == null ? 0 : n;
    }

    public record RunRow(LocalDate deliveryDate, BigDecimal soloCostTotal, BigDecimal planCostTotal, BigDecimal kmTotal,
                         BigDecimal kmSolo, BigDecimal co2Total, BigDecimal co2Solo, BigDecimal fillFloor,
                         BigDecimal fillWeight) {
    }

    /**
     * Planning runs of the platform carrier with GRAPHHOPPER matrices only: FALLBACK runs are excluded from savings
     * KPIs (T-AN-02), partner fleets' runs from platform logistics KPIs (WS-6 §5.10).
     */
    public List<RunRow> planningRuns(LocalDate from, LocalDate toExclusive) {
        return jdbc.query("""
                SELECT * FROM planning_run_facts
                WHERE delivery_date >= :from AND delivery_date < :to
                  AND COALESCE(matrix_source, 'GRAPHHOPPER') <> 'FALLBACK'
                  AND carrier_company_id = :platform
                """, new MapSqlParameterSource("from", from).addValue("to", toExclusive)
                .addValue("platform", platformCompanyId), (rs, i) -> new RunRow(
                rs.getObject("delivery_date", LocalDate.class), rs.getBigDecimal("solo_cost_total"),
                rs.getBigDecimal("plan_cost_total"), rs.getBigDecimal("km_total"), rs.getBigDecimal("km_solo"),
                rs.getBigDecimal("co2_kg_total"), rs.getBigDecimal("co2_kg_solo"), rs.getBigDecimal("avg_fill_floor"),
                rs.getBigDecimal("avg_fill_weight")));
    }

    public record InvoiceRow(UUID buyerId, BigDecimal gross, BigDecimal paid, BigDecimal balance, Instant issuedAt,
                             Instant paidAt, boolean overdue, boolean cancelled) {
    }

    public List<InvoiceRow> invoicesOfBuyer(UUID buyer) {
        return jdbc.query("SELECT * FROM payment_facts WHERE buyer_company_id = :c",
                new MapSqlParameterSource("c", buyer), (rs, i) -> new InvoiceRow(
                        rs.getObject("buyer_company_id", UUID.class), rs.getBigDecimal("gross"), rs.getBigDecimal("paid"),
                        rs.getBigDecimal("balance"), instant(rs, "issued_at"), instant(rs, "paid_at"),
                        rs.getBoolean("overdue"), rs.getBoolean("cancelled")));
    }

    public record ScoreRow(UUID companyId, BigDecimal buyerRisk, String buyerTier, BigDecimal previousBuyerRisk,
                           BigDecimal sellerScore, BigDecimal previousSellerScore, Instant updatedAt,
                           Instant riskPublishedAt) {
    }

    public Map<UUID, ScoreRow> riskScores() {
        Map<UUID, ScoreRow> result = new HashMap<>();
        jdbc.query("SELECT * FROM risk_scores", rs -> {
            ScoreRow row = new ScoreRow(rs.getObject("company_id", UUID.class), rs.getBigDecimal("buyer_risk"),
                    rs.getString("buyer_tier"), rs.getBigDecimal("previous_buyer_risk"),
                    rs.getBigDecimal("seller_score"), rs.getBigDecimal("previous_seller_score"),
                    instant(rs, "updated_at"), instant(rs, "risk_published_at"));
            result.put(row.companyId(), row);
        });
        return result;
    }

    public void saveRiskScore(UUID companyId, BigDecimal buyerRisk, String tier, BigDecimal sellerScore, Instant at) {
        jdbc.update("""
                INSERT INTO risk_scores (company_id, buyer_risk, buyer_tier, seller_score, updated_at)
                VALUES (:id, CAST(:risk AS numeric), :tier, CAST(:seller AS numeric), :at)
                ON CONFLICT (company_id) DO UPDATE SET
                    previous_buyer_risk = CASE WHEN risk_scores.buyer_risk IS DISTINCT FROM EXCLUDED.buyer_risk
                                               THEN risk_scores.buyer_risk ELSE risk_scores.previous_buyer_risk END,
                    previous_seller_score = CASE WHEN risk_scores.seller_score IS DISTINCT FROM EXCLUDED.seller_score
                                                 THEN risk_scores.seller_score ELSE risk_scores.previous_seller_score END,
                    updated_at = CASE WHEN risk_scores.buyer_risk IS DISTINCT FROM EXCLUDED.buyer_risk
                                        OR risk_scores.seller_score IS DISTINCT FROM EXCLUDED.seller_score
                                      THEN EXCLUDED.updated_at ELSE risk_scores.updated_at END,
                    buyer_risk = EXCLUDED.buyer_risk, buyer_tier = EXCLUDED.buyer_tier,
                    seller_score = EXCLUDED.seller_score
                """, new MapSqlParameterSource("id", companyId).addValue("risk", buyerRisk).addValue("tier", tier)
                .addValue("seller", sellerScore).addValue("at", Timestamp.from(at)));
    }

    /** Records that {@code CompanyRiskScored} for this buyer went to the outbox (tier change or heartbeat). */
    public void markRiskPublished(UUID companyId, Instant at) {
        jdbc.update("UPDATE risk_scores SET risk_published_at = :at WHERE company_id = :id",
                new MapSqlParameterSource("id", companyId).addValue("at", Timestamp.from(at)));
    }

    // ------------------------------------------------------------------------------------------------

    private static MapSqlParameterSource range(Instant from, Instant to) {
        return new MapSqlParameterSource("from", Timestamp.from(from)).addValue("to", Timestamp.from(to));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }

    private static Boolean nullableBool(ResultSet rs, String column) throws SQLException {
        boolean value = rs.getBoolean(column);
        return rs.wasNull() ? null : value;
    }

    private static final RowMapper<OrderRow> ORDER_MAPPER = (rs, i) -> new OrderRow(
            rs.getObject("order_id", UUID.class), rs.getString("order_number"),
            rs.getObject("buyer_company_id", UUID.class), rs.getObject("seller_company_id", UUID.class),
            rs.getString("status"), rs.getBigDecimal("goods_net"), rs.getBigDecimal("delivery_price_net"),
            rs.getBigDecimal("solo_cost_net"), rs.getBigDecimal("allocated_cost_net"),
            rs.getBigDecimal("commission_net"), rs.getBigDecimal("cogs_net"), instant(rs, "submitted_at"),
            instant(rs, "paid_at"), instant(rs, "delivered_at"), instant(rs, "completed_at"),
            instant(rs, "cancelled_at"), rs.getString("cancel_reason"), nullableBool(rs, "on_time"),
            nullableBool(rs, "in_full"), rs.getBigDecimal("lead_time_hours"), rs.getBoolean("disputed"),
            nullableBool(rs, "dispute_upheld"), rs.getInt("pickup_failures"), rs.getInt("pickups"));

    private static final RowMapper<LineRow> LINE_MAPPER = (rs, i) -> new LineRow(
            rs.getObject("order_id", UUID.class), rs.getString("line_key"), rs.getString("offer_id"),
            rs.getString("product_id"), rs.getString("sku"), rs.getString("product_name"),
            rs.getString("category_key"), rs.getString("category_label"), rs.getBigDecimal("quantity"),
            rs.getString("unit"), rs.getBigDecimal("unit_price_net"), rs.getBigDecimal("line_net"),
            rs.getBigDecimal("cogs_net"));
}
