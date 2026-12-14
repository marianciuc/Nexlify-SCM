package com.marianciuc.nexifly.analytics.projection;

import org.junit.jupiter.api.Tag;
import com.marianciuc.nexifly.analytics.logistics.LogisticsSavingsService;
import com.marianciuc.nexifly.analytics.service.BuyerAnalyticsService;
import com.marianciuc.nexifly.analytics.service.RiskScoreService;
import com.marianciuc.nexifly.analytics.service.SellerAnalyticsService;
import com.marianciuc.nexifly.analytics.web.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Projection updaters against a real Postgres: idempotency, out-of-order events, KPI read-back (IT-AN-01). */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "nexlify.outbox.relay.enabled=false",
        "nexlify.analytics.recompute-on-startup=false"})
@Tag("integration")
class ProjectionIntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=analytics");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    static final UUID BUYER = UUID.fromString("00000000-0000-0000-0000-000000000010");
    static final UUID SELLER = UUID.fromString("00000000-0000-0000-0000-000000000020");

    @Autowired
    AnalyticsEventListener listener;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    BuyerAnalyticsService buyerAnalytics;
    @Autowired
    SellerAnalyticsService sellerAnalytics;
    @Autowired
    RiskScoreService riskScores;
    @Autowired
    LogisticsSavingsService logisticsSavings;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE order_facts, order_line_facts, payment_facts, shipment_facts, stock_facts, rfq_facts, "
                + "planning_run_facts, trip_facts, "
                + "company_dim, risk_scores, processed_events, outbox_events");
    }

    static String envelope(UUID eventId, String type, Instant at, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"%s","producer":"test",
                 "aggregateType":"Order","aggregateId":"%s","tenantId":null,"payload":%s}
                """.formatted(eventId, type, at, UUID.randomUUID(), payload);
    }

    static String submitted(UUID orderId, Instant at) {
        return """
                {"orderId":"%s","orderNumber":"ZAM/2026/11/0001","buyerCompanyId":"%s","sellerCompanyId":"%s",
                 "source":"CHECKOUT","createdAt":"%s",
                 "lines":[{"offerId":"off-1","sku":"FOL-1","productName":"Folia","category":"Opakowania","qty":10,"unitPriceNet":"21.90"},
                          {"offerId":"off-2","productName":"Karton","qty":"5","unitPriceNet":{"amount":"4.80","currency":"PLN"}}],
                 "goodsNet":{"amount":"243.00","currency":"PLN"},"deliveryPriceNet":{"amount":"180.00","currency":"PLN"},
                 "commissionNet":{"amount":"7.29","currency":"PLN"}}
                """.formatted(orderId, BUYER, SELLER, at);
    }

    @Test
    void duplicateEventIsProjectedOnce() {
        UUID orderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant at = Instant.now().minus(2, ChronoUnit.DAYS);
        String bid = envelope(UUID.randomUUID(), "BidSubmitted", at, "{\"rfqId\":\"" + orderId + "\",\"bidId\":\"" + UUID.randomUUID() + "\"}");
        assertThat(listener.handle("order-events", envelope(eventId, "OrderSubmitted", at, submitted(orderId, at)))).isTrue();
        assertThat(listener.handle("order-events", envelope(eventId, "OrderSubmitted", at, submitted(orderId, at)))).isFalse();
        assertThat(listener.handle("rfq-events", bid)).isTrue();
        assertThat(listener.handle("rfq-events", bid)).isFalse();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_line_facts WHERE order_id = ?", Long.class, orderId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT goods_net FROM order_facts WHERE order_id = ?", String.class, orderId)).isEqualTo("243.00");
        assertThat(jdbc.queryForObject("SELECT bids FROM rfq_facts WHERE rfq_id = ?", Integer.class, orderId)).isEqualTo(1);
    }

    @Test
    void outOfOrderEventsKeepTheLatestStatusAndFillGaps() { // T-AN-03
        UUID orderId = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        Instant submittedAt = Instant.now().minus(3, ChronoUnit.DAYS);
        Instant completedAt = submittedAt.plus(30, ChronoUnit.HOURS);
        // completion and delivery arrive before submission and planning
        listener.handle("order-events", envelope(UUID.randomUUID(), "OrderCompleted", completedAt, """
                {"orderId":"%s","completedAt":"%s","onTime":true,"inFull":true,"leadTimeHours":30}
                """.formatted(orderId, completedAt)));
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "ShipmentDelivered", completedAt, """
                {"orderId":"%s","shipmentId":"%s","deliveredAt":"%s","podId":"p1","inFull":true,"withinWindow":true}
                """.formatted(orderId, shipmentId, completedAt)));
        listener.handle("order-events", envelope(UUID.randomUUID(), "OrderSubmitted", submittedAt, submitted(orderId, submittedAt)));
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "ShipmentPlanned", submittedAt.plusSeconds(60), """
                {"orderId":"%s","shipmentId":"%s","tripId":"%s","planningRunId":"%s","allocatedCostNet":{"amount":"160.00"},
                 "soloCostNet":{"amount":"250.00"}}
                """.formatted(orderId, shipmentId, UUID.randomUUID(), UUID.randomUUID())));
        listener.handle("inventory-events", envelope(UUID.randomUUID(), "StockConsumed", completedAt, """
                {"orderId":"%s","shipmentId":"%s","movements":[{"batchNumber":"B1","qty":10,"unitCostNet":"16.20"},
                 {"batchNumber":"B2","qty":5,"cogsNet":"15.50"}]}
                """.formatted(orderId, shipmentId)));

        assertThat(jdbc.queryForObject("SELECT status FROM order_facts WHERE order_id = ?", String.class, orderId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT solo_cost_net FROM order_facts WHERE order_id = ?", String.class, orderId)).isEqualTo("250.00");
        assertThat(jdbc.queryForObject("SELECT cogs_net FROM order_facts WHERE order_id = ?", String.class, orderId)).isEqualTo("177.50");

        Dto.BuyerDashboardAnalytics dashboard = buyerAnalytics.dashboard(BUYER, "7");
        assertThat(dashboard.empty()).isFalse();
        assertThat(dashboard.otifPct()).isEqualTo(100.0);
        assertThat(dashboard.otifTotal()).isEqualTo(1);
        assertThat(dashboard.savings()).isEqualTo("70.00"); // 250 solo − 180 delivery
        assertThat(dashboard.leadTimeDays()).isEqualTo(1.3);
        // profit KPIs moved to the profit marts: ProfitMartIntegrationTest
    }

    @Test
    void emptyBuyerHasNullKpisNotConstants() { // T-AN-06
        Dto.BuyerDashboardAnalytics dashboard = buyerAnalytics.dashboard(BUYER, "30");
        assertThat(dashboard.empty()).isTrue();
        assertThat(dashboard.otifPct()).isNull();
        assertThat(dashboard.savings()).isNull();
        assertThat(dashboard.leadTimeDays()).isNull();
        Dto.SellerScorecard scorecard = sellerAnalytics.scorecard(SELLER);
        assertThat(scorecard.score()).isNull();
        assertThat(scorecard.ordersInWindow()).isZero();
    }

    @Test
    void tierChangePublishesCompanyRiskScoredOnce() { // T-AN-08 (publication part)
        listener.handle("user-events", envelope(UUID.randomUUID(), "CompanyRegistered", Instant.now().minus(200, ChronoUnit.DAYS), """
                {"companyId":"%s","name":"Hurtownia Bałtyk","taxId":"5833104512","capabilities":["BUY"]}
                """.formatted(BUYER)));
        listener.handle("user-events", envelope(UUID.randomUUID(), "CompanyVerified", Instant.now().minus(190, ChronoUnit.DAYS), """
                {"companyId":"%s","capabilities":["BUY"],"taxId":"5833104512","kybTier":"LOW"}
                """.formatted(BUYER)));
        riskScores.nightly();
        riskScores.nightly();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'CompanyRiskScored'", Long.class))
                .isEqualTo(1);
        assertThat(riskScores.companyScores()).singleElement().satisfies(row -> {
            assertThat(row.buyerTier()).isEqualTo("A");
            assertThat(row.kyb()).isEqualTo("LOW");
            assertThat(row.nip()).isEqualTo("5833104512");
            assertThat(row.isNew()).isFalse();
        });

        // T-RISK-05 heartbeat: a day later the unchanged tier is re-confirmed so orders' R8 (48 h) does not fire
        // (recompute() directly: nightly() is held by ShedLock's lockAtLeastFor for a minute after the first run)
        assertThat(riskScores.recompute()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'CompanyRiskScored'", Long.class))
                .as("unchanged tier, last publication < 20 h ago: no heartbeat yet").isEqualTo(1);
        jdbc.update("UPDATE risk_scores SET risk_published_at = now() - interval '25 hours' WHERE company_id = ?", BUYER);
        assertThat(riskScores.recompute()).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT (payload->'payload'->>'tier') || '/' || coalesce(payload->'payload'->>'previousTier', '-') FROM outbox_events
                WHERE event_type = 'CompanyRiskScored' ORDER BY seq""", String.class))
                .containsExactly("A/-", "A/A");
        assertThat(jdbc.queryForObject("SELECT risk_published_at > now() - interval '1 hour' FROM risk_scores WHERE company_id = ?",
                Boolean.class, BUYER)).isTrue();
    }

    @Test
    void rfqAwardedIsParsedTolerantly() {
        UUID rfqId = UUID.randomUUID();
        listener.handle("rfq-events", envelope(UUID.randomUUID(), "RfqAwarded", Instant.now(), """
                {"rfqId":"%s","rfqNumber":"RFQ/2026/0001","buyerCompanyId":"%s","awardedAt":"%s","currency":"PLN",
                 "lines":[{"rfqLineId":"l1","bidId":"%s","sellerCompanyId":"%s","quantity":"100","unitPriceNet":"17.90",
                           "lineTotalNet":"1790.00"}],
                 "totalNet":"1790.00"}
                """.formatted(rfqId, BUYER, Instant.now(), UUID.randomUUID(), SELLER)));
        assertThat(jdbc.queryForObject("SELECT awarded_total FROM rfq_facts WHERE rfq_id = ?", String.class, rfqId))
                .isEqualTo("1790.00");
    }

    @Test
    void rfqClosedEarlyIsNotACancellation() {
        UUID rfqId = UUID.randomUUID();
        Instant closedAt = Instant.parse("2026-11-27T09:15:00Z");
        listener.handle("rfq-events", envelope(UUID.randomUUID(), "RfqPublished", closedAt.minusSeconds(3600), """
                {"rfqId":"%s","rfqNumber":"RFQ/2026/0042","buyerCompanyId":"%s","title":"Folia 23 µm",
                 "deadline":"2026-11-30T12:00:00Z","invitedSellerIds":["%s"]}
                """.formatted(rfqId, BUYER, SELLER)));
        assertThat(listener.handle("rfq-events", envelope(UUID.randomUUID(), "RfqClosed", closedAt, """
                {"rfqId":"%s","rfqNumber":"RFQ/2026/0042","buyerCompanyId":"%s","reason":"BUYER","title":"Folia 23 µm",
                 "deadline":"2026-11-30T12:00:00Z","closedAt":"%s","invitedSellerIds":["%s"],
                 "notifiedSellerIds":["%s","%s"]}
                """.formatted(rfqId, BUYER, closedAt, SELLER, SELLER, UUID.randomUUID())))).isTrue();
        var row = jdbc.queryForMap("SELECT * FROM rfq_facts WHERE rfq_id = ?", rfqId);
        assertThat(row.get("cancelled_at")).isNull();
        assertThat(((java.sql.Timestamp) row.get("closed_at")).toInstant()).isEqualTo(closedAt);
        assertThat(row.get("close_reason")).isEqualTo("BUYER");
        assertThat(row.get("title")).isEqualTo("Folia 23 µm");
        assertThat(((java.sql.Timestamp) row.get("deadline")).toInstant()).isEqualTo(Instant.parse("2026-11-30T12:00:00Z"));
        assertThat(row.get("invited_sellers")).isEqualTo(1);
        assertThat(row.get("notified_sellers")).isEqualTo(2);
        assertThat(row.get("rfq_number")).isEqualTo("RFQ/2026/0042");
    }

    @Test
    void rfqCancelledSetsCancellationOnly() {
        UUID rfqId = UUID.randomUUID();
        assertThat(listener.handle("rfq-events", envelope(UUID.randomUUID(), "RfqCancelled", Instant.now(), """
                {"rfqId":"%s","rfqNumber":"RFQ/2026/0043","buyerCompanyId":"%s","reason":"NO_LONGER_NEEDED","notifiedSellerIds":[]}
                """.formatted(rfqId, BUYER)))).isTrue();
        var row = jdbc.queryForMap("SELECT * FROM rfq_facts WHERE rfq_id = ?", rfqId);
        assertThat(row.get("cancelled_at")).isNotNull();
        assertThat(row.get("cancel_reason")).isEqualTo("NO_LONGER_NEEDED");
        assertThat(row.get("closed_at")).isNull();
    }

    static String runCompleted(String runId, String date, String solo, String plan, String source, String depot) {
        return """
                {"planningRunId":"%s","deliveryDate":"%s","shipments":8,"trips":3,"unassigned":1,
                 "soloCostTotal":{"amount":"%s","currency":"PLN"},"planCostTotal":{"amount":"%s","currency":"PLN"},
                 "savings":{"amount":"0.00","currency":"PLN"},"savingsPct":0.1,"kmTotal":600.0,"kmSolo":800.0,
                 "co2KgTotal":540.0,"co2KgSolo":720.0,"solveMillis":1200,"matrixSource":"%s",
                 "tripsDetail":[{"tripId":"%s","tripNumber":"TR-%s","vehicleType":"VAN_3_5T","depotId":"%s","shipments":3,
                                 "sellers":2,"plannedKm":200.0,"emptyKm":20.0,"plannedCost":{"amount":"500.00","currency":"PLN"},
                                 "peakFill":{"weight":0.5,"floor":0.4,"volume":0.4},"co2Kg":180.0}]}
                """.formatted(runId, date, solo, plan, source, UUID.randomUUID(), runId, depot);
    }

    @Test
    void numericPlanningRunIdsFeedTheSavingsReport() { // note 13 §5, T-AN-02
        assertThat(listener.handle("logistics-events", envelope(UUID.randomUUID(), "PlanningRunCompleted", Instant.now(),
                runCompleted("1201", "2026-11-20", "1000.00", "700.00", "GRAPHHOPPER", "WAW1")))).isTrue();
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "PlanningRunCompleted", Instant.now(),
                runCompleted("1202", "2026-11-21", "2000.00", "1500.00", "GRAPHHOPPER", "SZC1")));
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "PlanningRunCompleted", Instant.now(),
                runCompleted("1203", "2026-11-21", "900.00", "1000.00", "FALLBACK", "WAW1")));
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "PlanningRunCompleted", Instant.now(),
                runCompleted("1204", "2026-12-01", "900.00", "100.00", "GRAPHHOPPER", "WAW1")));

        assertThat(jdbc.queryForObject("SELECT depot_ids FROM planning_run_facts WHERE planning_run_id = '1201'", String.class))
                .isEqualTo("WAW1");
        assertThat(jdbc.queryForObject("SELECT trip_number FROM trip_facts WHERE planning_run_id = '1201'", String.class))
                .isEqualTo("TR-1201");

        var report = logisticsSavings.savings("2026-11-01", "2026-11-30", null);
        assertThat(report.excludedFallbackRuns()).isEqualTo(1);
        assertThat(report.fallbackRunsIncluded()).isFalse();
        assertThat(report.runs()).extracting(LogisticsSavingsService.RunSavings::planningRunId).containsExactly("1201", "1202");
        assertThat(report.totals().savings()).isEqualByComparingTo("800.00");
        assertThat(report.totals().soloCost()).isEqualByComparingTo("3000.00");
        assertThat(report.totals().savingsPct()).isEqualTo(0.2667);
        assertThat(report.totals().kmSaved()).isEqualByComparingTo("400");
        assertThat(report.totals().co2KgSaved()).isEqualByComparingTo("360");
        assertThat(report.totals().trips()).isEqualTo(6);
        assertThat(report.series()).hasSize(2);
        assertThat(report.series().get(1).savings()).isEqualByComparingTo("500.00");

        var waw = logisticsSavings.savings("2026-11-01", "2026-11-30", "waw1");
        assertThat(waw.depotId()).isEqualTo("WAW1");
        assertThat(waw.runs()).extracting(LogisticsSavingsService.RunSavings::planningRunId).containsExactly("1201");
        assertThat(waw.runs().get(0).depots()).containsExactly("WAW1");
    }

    @Test
    void olderPlanningRunEventDoesNotOverwriteANewerOne() {
        Instant now = Instant.now();
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "PlanningRunCompleted", now,
                runCompleted("1301", "2026-11-20", "1000.00", "700.00", "GRAPHHOPPER", "WAW1")));
        listener.handle("logistics-events", envelope(UUID.randomUUID(), "PlanningRunCompleted", now.minusSeconds(60),
                runCompleted("1301", "2026-11-20", "1000.00", "999.00", "GRAPHHOPPER", "WAW1")));
        assertThat(jdbc.queryForObject("SELECT plan_cost_total FROM planning_run_facts WHERE planning_run_id = '1301'",
                String.class)).isEqualTo("700.00");
    }

    @Test
    void malformedMessagesAreSkipped() {
        assertThat(listener.handle("order-events", "not json")).isFalse();
        assertThat(listener.handle("order-events", envelope(UUID.randomUUID(), "SomethingNew", Instant.now(), "{}"))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_facts", Long.class)).isZero();
    }

    @Test
    void stockEventsOfAProductWithoutOfferAreProjectedAndCreateNoOrderStub() {
        UUID product = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        UUID warehouse = UUID.randomUUID();
        UUID doc = UUID.randomUUID();
        Instant now = Instant.now();
        String[][] events = {
                {"StockReceived", "{\"warehouseId\":\"%s\",\"productId\":\"%s\",\"offerId\":\"%s\",\"batchNumber\":\"B1\","
                        + "\"qty\":12,\"expiryDate\":null,\"documentId\":\"%s\",\"unitCostNet\":\"4.50\"}"},
                {"StockConsumed", "{\"shipmentId\":null,\"reservationId\":\"%3$s\",\"wzNumber\":\"WZ/1\","
                        + "\"consumedAfterRelease\":false,\"movements\":[{\"offerId\":\"%3$s\",\"batchNumber\":\"B1\","
                        + "\"qty\":2,\"unitCostNet\":\"4.50\"}],\"cogsNet\":\"9.00\"}"},
                {"StockLevelLow", "{\"productId\":\"%2$s\",\"offerId\":\"%3$s\",\"sku\":\"SKU-1\",\"warehouseId\":\"%1$s\","
                        + "\"available\":3,\"reorderPoint\":5,\"sellerCompanyId\":\"%5$s\",\"notify\":[\"WAREHOUSE\"]}"},
                {"CostAdjusted", "{\"documentId\":\"%4$s\",\"number\":\"PZK/1\",\"refDocNo\":\"PZ/1\",\"offerId\":\"%3$s\","
                        + "\"batchNumber\":\"B1\",\"deltaUnitCostNet\":\"0.10\",\"consumedQty\":2,"
                        + "\"cogsAdjustmentNet\":\"0.20\",\"orderShares\":[]}"},
                {"StockAdjusted", "{\"documentId\":\"%4$s\",\"number\":\"RW/1\",\"type\":\"RW\",\"warehouseId\":\"%1$s\","
                        + "\"lines\":[{\"offerId\":\"%3$s\",\"qty\":-1,\"unitCostNet\":\"4.50\",\"reason\":\"LOSS\"}],"
                        + "\"valueNet\":\"4.50\"}"},
        };
        for (String[] ev : events) {
            String payload = ev[1].formatted(warehouse, product, product, doc, company);
            assertThat(listener.handle("inventory-events", envelope(UUID.randomUUID(), ev[0], now, payload))).isTrue();
        }
        assertThat(listener.handle("inventory-events", envelope(UUID.randomUUID(), "ProductUpserted", now,
                ("{\"productId\":\"%s\",\"companyId\":\"%s\",\"sku\":\"SKU-1\",\"name\":\"Klej\",\"gtin\":null,"
                        + "\"baseUnit\":\"szt\",\"vatRate\":\"23\",\"groupName\":null,\"brand\":null,"
                        + "\"status\":\"ACTIVE\",\"published\":false}").formatted(product, company)))).isTrue();

        // StockConsumed / StockAdjusted carry the product id inside movements/lines, so their rows have no product_id
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_facts", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_facts WHERE product_id = ?", Long.class,
                product.toString())).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_facts", Long.class)).isZero();
    }
}
