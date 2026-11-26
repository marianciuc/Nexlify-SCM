package com.marianciuc.nexifly.analytics.projection;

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

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE order_facts, order_line_facts, payment_facts, shipment_facts, stock_facts, rfq_facts, "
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

        Dto.ProfitReport profit = sellerAnalytics.profit(SELLER, "30d");
        assertThat(profit.revenue()).isEqualTo("243.00");
        assertThat(profit.cogs()).isEqualTo("177.50");
        assertThat(profit.commission()).isEqualTo("7.29");
        assertThat(profit.profit()).isEqualTo("58.21");
        assertThat(profit.orders()).singleElement().satisfies(o -> assertThat(o.profit().rows()).hasSize(2));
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
    void malformedMessagesAreSkipped() {
        assertThat(listener.handle("order-events", "not json")).isFalse();
        assertThat(listener.handle("order-events", envelope(UUID.randomUUID(), "SomethingNew", Instant.now(), "{}"))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_facts", Long.class)).isZero();
    }
}
