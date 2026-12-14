package com.marianciuc.nexifly.analytics.profit;

import org.junit.jupiter.api.Tag;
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
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Profit marts against a real Postgres (T-PRC-04, T-PRC-09, T-AN-07): the worked example of note 35 §5 rebuilt from
 * events that arrive out of order, estimate → actual COGS, PZK adjustment split by order shares, idempotency.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "nexlify.outbox.relay.enabled=false",
        "nexlify.analytics.recompute-on-startup=false"})
@Tag("integration")
class ProfitMartIntegrationTest {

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
    static final UUID OTHER_SELLER = UUID.fromString("00000000-0000-0000-0000-000000000030");
    static final String GLUE = "off-klej-c1t-25";
    static final String GROUT = "off-fuga-5";

    @Autowired
    ProfitMartListener listener;
    @Autowired
    ProfitAnalyticsService profit;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE profit_facts, platform_revenue_facts, profit_order_stage, profit_cost_entries, "
                + "profit_shipment_costs, batch_cost_dim, processed_events");
    }

    static String envelope(UUID eventId, String type, Instant at, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"%s","producer":"test",
                 "aggregateType":"Order","aggregateId":"%s","tenantId":null,"payload":%s}
                """.formatted(eventId, type, at, UUID.randomUUID(), payload);
    }

    boolean send(String type, Instant at, String payload) {
        return listener.handle(envelope(UUID.randomUUID(), type, at, payload));
    }

    /** Note 35 §5.1: 120 × glue at the TIER price 17.90 + 40 × grout 12.50, commission 3 %, delivery 596.27. */
    static String submitted(UUID orderId, UUID seller, Instant at) {
        return """
                {"orderId":"%s","orderNumber":"ZAM/2026/12/0001","buyerCompanyId":"%s","sellerCompanyId":"%s",
                 "source":"CHECKOUT",
                 "lines":[{"offerId":"%s","productId":"mp-klej","name":"Klej C1T 25 kg","qty":120,
                           "unitPriceNet":{"amount":"17.90","currency":"PLN"},"lineNet":{"amount":"2148.00","currency":"PLN"},"priceSource":"TIER"},
                          {"offerId":"%s","productId":"mp-fuga","name":"Fuga 5 kg","qty":40,
                           "unitPriceNet":{"amount":"12.50","currency":"PLN"},"lineNet":{"amount":"500.00","currency":"PLN"},"priceSource":"LIST"}],
                 "goodsNet":{"amount":"2648.00","currency":"PLN"},"deliveryPriceNet":{"amount":"596.27","currency":"PLN"},
                 "commissionNet":{"amount":"79.44","currency":"PLN"},"totalGross":{"amount":"3990.45","currency":"PLN"}}
                """.formatted(orderId, BUYER, seller, GLUE, GROUT);
    }

    void receiveBatches(Instant at) {
        send("StockReceived", at, """
                {"warehouseId":"%s","productId":"%s","offerId":"%s","batchNumber":"PZ-KLEJ-1","qty":500,"unitCostNet":"14.80","documentId":"%s"}
                """.formatted(UUID.randomUUID(), GLUE, GLUE, UUID.randomUUID()));
        send("StockReceived", at, """
                {"warehouseId":"%s","productId":"%s","offerId":"%s","batchNumber":"PZ-FUGA-1","qty":200,"unitCostNet":"8.717","documentId":"%s"}
                """.formatted(UUID.randomUUID(), GROUT, GROUT, UUID.randomUUID()));
    }

    String consumed(UUID orderId, UUID shipmentId) {
        return """
                {"orderId":"%s","shipmentId":"%s","reservationId":"%s","wzNumber":"WZ/1","consumedAfterRelease":false,
                 "movements":[{"batchNumber":"PZ-KLEJ-1","qty":120,"warehouseId":"%s","offerId":"%s"},
                              {"batchNumber":"PZ-FUGA-1","qty":40,"warehouseId":"%s","offerId":"%s"}],
                 "cogsNet":{"amount":"2124.68","currency":"PLN"}}
                """.formatted(orderId, shipmentId, UUID.randomUUID(), UUID.randomUUID(), GLUE, UUID.randomUUID(), GROUT);
    }

    String planned(UUID orderId, UUID shipmentId) {
        return """
                {"orderId":"%s","shipmentId":"%s","kind":"ORDER","tripId":"%s","planningRunId":"7",
                 "allocatedCostNet":{"amount":"433.65","currency":"PLN"},"soloCostNet":{"amount":"619.50","currency":"PLN"}}
                """.formatted(orderId, shipmentId, UUID.randomUUID());
    }

    @Test
    void workedExampleOfNote35IsRebuiltFromOutOfOrderEvents() { // T-PRC-04
        UUID orderId = UUID.randomUUID();
        UUID shipmentId = UUID.randomUUID();
        Instant placed = Instant.now().minus(2, ChronoUnit.DAYS);
        receiveBatches(placed.minus(10, ChronoUnit.DAYS));
        // logistics and inventory facts arrive before the order itself
        assertThat(send("ShipmentPlanned", placed.plusSeconds(3600), planned(orderId, shipmentId))).isTrue();
        assertThat(send("StockConsumed", placed.plusSeconds(7200), consumed(orderId, shipmentId))).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM profit_facts", Long.class)).isZero();
        assertThat(send("OrderSubmitted", placed, submitted(orderId, SELLER, placed))).isTrue();

        assertThat(jdbc.queryForList("SELECT goods_net, cogs_actual, commission_net, seller_profit FROM profit_facts "
                + "WHERE order_id = ? ORDER BY line_no", orderId))
                .extracting(r -> r.get("goods_net") + "|" + r.get("cogs_actual") + "|" + r.get("commission_net") + "|" + r.get("seller_profit"))
                .containsExactly("2148.00|1776.00|64.44|307.56", "500.00|348.68|15.00|136.32");
        assertThat(jdbc.queryForObject("SELECT logistics_margin FROM platform_revenue_facts WHERE order_id = ?",
                String.class, orderId)).isEqualTo("162.62");

        Dto.OrderProfit order = profit.order(orderId, SELLER, false);
        assertThat(order.revenue()).isEqualTo("2648.00");
        assertThat(order.cogs()).isEqualTo("2124.68");
        assertThat(order.commission()).isEqualTo("79.44");
        assertThat(order.profit()).isEqualTo("443.88");
        assertThat(order.marginPct()).isEqualTo(16.8); // 16.76 % rounded to 1 dp
        assertThat(order.rows()).extracting(Dto.ProfitRow::batch).containsExactly("PZ-KLEJ-1", "PZ-FUGA-1");

        LocalDate day = LocalDate.ofInstant(placed, ZoneId.of("Europe/Warsaw"));
        Dto.PlatformRevenueReport platform = profit.platform(day.minusDays(1).toString(), day.plusDays(1).toString());
        assertThat(platform.commission()).isEqualTo("79.44");
        assertThat(platform.logisticsMargin()).isEqualTo("162.62");
        assertThat(platform.revenue()).isEqualTo("242.06");
        assertThat(platform.gmv()).isEqualTo("3244.27");
        assertThat(platform.takeRatePct()).isEqualTo(7.46);
        assertThat(platform.ordersWithDeliveryCost()).isEqualTo(1);

        Dto.ProfitReport report = profit.sellerReport(SELLER, "30d");
        assertThat(report.profit()).isEqualTo("443.88");
        assertThat(report.orders()).singleElement().satisfies(o -> assertThat(o.number()).isEqualTo("ZAM/2026/12/0001"));
    }

    @Test
    void estimateIsReplacedByActualAndDuplicatesAreIgnored() { // T-PRC-09
        UUID orderId = UUID.randomUUID();
        Instant placed = Instant.now().minus(1, ChronoUnit.DAYS);
        receiveBatches(placed.minus(5, ChronoUnit.DAYS));
        send("OrderSubmitted", placed, submitted(orderId, SELLER, placed));
        assertThat(jdbc.queryForList("SELECT cogs_estimate, cogs_actual FROM profit_facts WHERE order_id = ? ORDER BY line_no", orderId))
                .extracting(r -> r.get("cogs_estimate") + "|" + r.get("cogs_actual"))
                .containsExactly("1776.00|null", "348.68|null");

        UUID eventId = UUID.randomUUID();
        String event = envelope(eventId, "StockConsumed", placed.plusSeconds(60), consumed(orderId, UUID.randomUUID())
                .replace("2124.68", "2130.00")); // actual differs from the estimate
        assertThat(listener.handle(event)).isTrue();
        assertThat(listener.handle(event)).isFalse();
        assertThat(jdbc.queryForObject("SELECT SUM(cogs_actual) FROM profit_facts WHERE order_id = ?", String.class, orderId))
                .isEqualTo("2130.00");
        Dto.SellerProfitBreakdown breakdown = profit.sellerBreakdown(SELLER, null, null, "offer");
        assertThat(breakdown.cogs()).isEqualTo("2130.00");
        assertThat(breakdown.linesWithActualCogs()).isEqualTo(2);
        assertThat(breakdown.cogsEstimateErrorPct()).isPositive();
        assertThat(breakdown.rows()).extracting(Dto.ProfitGroupRow::key).containsExactlyInAnyOrder(GLUE, GROUT);
    }

    @Test
    void costAdjustmentIsSplitByOrderSharesAndCancelledOrdersDropOut() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        Instant placed = Instant.now().minus(3, ChronoUnit.DAYS);
        send("OrderSubmitted", placed, submitted(first, SELLER, placed));
        send("OrderSubmitted", placed, submitted(second, SELLER, placed).replace("ZAM/2026/12/0001", "ZAM/2026/12/0002"));
        // PZK +0.50 per unit on the glue batch: 180 issued units (120 + 60 of the second order's 120) → 90.00
        send("CostAdjusted", placed.plusSeconds(600), """
                {"documentId":"%s","number":"PZK/1","refDocNo":"PZ/1","offerId":"%s","batchNumber":"PZ-KLEJ-1",
                 "deltaUnitCostNet":"0.50","consumedQty":180,"cogsAdjustmentNet":"90.00",
                 "orderShares":[{"orderId":"%s","orderNo":"ZAM/2026/12/0001","qty":120},{"orderId":null,"orderNo":"ZAM/2026/12/0002","qty":60}]}
                """.formatted(UUID.randomUUID(), GLUE, first));
        assertThat(jdbc.queryForObject("SELECT cogs_adjustment FROM profit_facts WHERE order_id = ? AND line_no = 1", String.class, first))
                .isEqualTo("60.00");
        assertThat(jdbc.queryForObject("SELECT cogs_adjustment FROM profit_facts WHERE order_id = ? AND line_no = 1", String.class, second))
                .isEqualTo("30.00");
        Dto.OrderProfit adjusted = profit.order(first, SELLER, false);
        assertThat(adjusted.rows().getFirst().adjusted()).isTrue();
        assertThat(adjusted.marginBeforeAdjustmentPct()).isNotNull();

        send("OrderCancelled", placed.plusSeconds(900), "{\"orderId\":\"%s\",\"reason\":\"BUYER\"}".formatted(second));
        assertThat(profit.sellerReport(SELLER, "30d").orders()).singleElement()
                .satisfies(o -> assertThat(o.orderId()).isEqualTo(first.toString()));
    }

    @Test
    void commissionAccruedOverridesTheSnapshotAndForeignSellerGets404() {
        UUID orderId = UUID.randomUUID();
        Instant placed = Instant.now().minus(1, ChronoUnit.DAYS);
        send("OrderSubmitted", placed, submitted(orderId, SELLER, placed));
        send("CommissionAccrued", placed.plusSeconds(60), """
                {"orderId":"%s","sellerCompanyId":"%s","goodsNet":{"amount":"2648.00"},"commissionNet":{"amount":"80.00"},"period":"2026-12"}
                """.formatted(orderId, SELLER));
        assertThat(profit.order(orderId, SELLER, false).commission()).isEqualTo("80.00");
        assertThat(profit.order(orderId, null, true).commission()).isEqualTo("80.00");
        assertThatThrownBy(() -> profit.order(orderId, OTHER_SELLER, false))
                .hasMessageContaining(orderId.toString());
    }

    @Test
    void withoutBatchCostsTheEstimateComesFromObservedActuals() {
        UUID picked = UUID.randomUUID();
        UUID waiting = UUID.randomUUID();
        Instant placed = Instant.now().minus(2, ChronoUnit.DAYS);
        send("OrderSubmitted", placed, submitted(picked, SELLER, placed));
        send("OrderSubmitted", placed.plusSeconds(60), submitted(waiting, SELLER, placed.plusSeconds(60)));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM profit_facts WHERE cogs_estimate IS NOT NULL", Long.class)).isZero();
        // no StockReceived seen: the multi-offer cogsNet is split by line price, then becomes the offers' cost reference
        send("StockConsumed", placed.plusSeconds(600), consumed(picked, UUID.randomUUID()));
        assertThat(jdbc.queryForObject("SELECT SUM(cogs_actual) FROM profit_facts WHERE order_id = ?", String.class, picked))
                .isEqualTo("2124.68");
        assertThat(jdbc.queryForObject("SELECT SUM(cogs_estimate) FROM profit_facts WHERE order_id = ?", String.class, waiting))
                .isEqualTo("2124.68");
        assertThat(profit.order(waiting, SELLER, false).cogs()).isEqualTo("2124.68");
    }

    /** OrderSubmitted with the additive line snapshots of note 35 §10 (as orders now sends them). */
    static String submittedWithSnapshots(UUID orderId, String number, boolean withCategory) {
        String category = withCategory ? "\"categoryId\":\"chem-kleje\"," : "";
        return """
                {"orderId":"%s","orderNumber":"%s","buyerCompanyId":"%s","sellerCompanyId":"%s","source":"CHECKOUT",
                 "lines":[{"offerId":"%s","productId":"mp-klej","masterProductId":"mp-klej",%s"unit":"worek",
                           "name":"Klej C1T 25 kg","qty":120,"commissionRatePct":3,
                           "unitCostEstimateNet":{"amount":"15.00","currency":"PLN"},
                           "unitPriceNet":{"amount":"17.90","currency":"PLN"},"lineNet":{"amount":"2148.00","currency":"PLN"},"priceSource":"TIER"},
                          {"offerId":"%s","productId":"mp-fuga","name":"Fuga 5 kg","qty":40,"unit":"wiadro",
                           "commissionRatePct":3,"commissionNet":{"amount":"15.00","currency":"PLN"},
                           "unitCostEstimateNet":{"amount":"9.00","currency":"PLN"},
                           "unitPriceNet":{"amount":"12.50","currency":"PLN"},"lineNet":{"amount":"500.00","currency":"PLN"},"priceSource":"LIST"}],
                 "goodsNet":{"amount":"2648.00","currency":"PLN"},"deliveryPriceNet":{"amount":"596.27","currency":"PLN"},
                 "commissionNet":{"amount":"79.44","currency":"PLN"},"totalGross":{"amount":"3990.45","currency":"PLN"}}
                """.formatted(orderId, number, BUYER, SELLER, GLUE, category, GROUT);
    }

    @Test
    void lineSnapshotsFromTheEventWinOverDerivedValues() {
        UUID orderId = UUID.randomUUID();
        Instant placed = Instant.now().minus(1, ChronoUnit.DAYS);
        receiveBatches(placed.minus(5, ChronoUnit.DAYS)); // derivation would give 14.80 / 8.717
        send("OrderSubmitted", placed, submittedWithSnapshots(orderId, "ZAM/2026/12/0101", true));

        assertThat(jdbc.queryForList("SELECT cogs_estimate, category_id, unit, commission_net FROM profit_facts "
                + "WHERE order_id = ? ORDER BY line_no", orderId))
                .extracting(r -> r.get("cogs_estimate") + "|" + r.get("category_id") + "|" + r.get("unit") + "|" + r.get("commission_net"))
                // glue: commission from commissionRatePct (2148 × 3 %), grout: commissionNet as sent
                .containsExactly("1800.00|chem-kleje|worek|64.44", "360.00|null|wiadro|15.00");

        // a later event without categoryId falls back to the category already known for the offer
        UUID next = UUID.randomUUID();
        send("OrderSubmitted", placed.plusSeconds(60), submittedWithSnapshots(next, "ZAM/2026/12/0102", false));
        assertThat(jdbc.queryForObject("SELECT category_id FROM profit_facts WHERE order_id = ? AND line_no = 1",
                String.class, next)).isEqualTo("chem-kleje");
        assertThat(profit.sellerBreakdown(SELLER, null, null, "category").rows())
                .extracting(Dto.ProfitGroupRow::key).contains("chem-kleje");
    }

    @Test
    void movementUnitCostsSplitTheCogsWithoutStockReceived() {
        UUID orderId = UUID.randomUUID();
        Instant placed = Instant.now().minus(1, ChronoUnit.DAYS);
        send("OrderSubmitted", placed, submitted(orderId, SELLER, placed));
        // no StockReceived seen: movements carry unitCostNet (14.80 × 120 = 1776.00, 8.717 × 40 = 348.68)
        send("StockConsumed", placed.plusSeconds(600), consumed(orderId, UUID.randomUUID())
                .replace("\"offerId\":\"" + GLUE + "\"}", "\"offerId\":\"" + GLUE + "\",\"unitCostNet\":\"14.80\"}")
                .replace("\"offerId\":\"" + GROUT + "\"}", "\"offerId\":\"" + GROUT + "\",\"unitCostNet\":\"8.717\"}"));
        assertThat(jdbc.queryForList("SELECT cogs_actual FROM profit_facts WHERE order_id = ? ORDER BY line_no", orderId))
                .extracting(r -> String.valueOf(r.get("cogs_actual")))
                .containsExactly("1776.00", "348.68");
        // the batch costs now also serve as the estimate of later orders of these offers
        UUID later = UUID.randomUUID();
        send("OrderSubmitted", placed.plusSeconds(900), submitted(later, SELLER, placed.plusSeconds(900))
                .replace("ZAM/2026/12/0001", "ZAM/2026/12/0003"));
        assertThat(jdbc.queryForList("SELECT cogs_estimate FROM profit_facts WHERE order_id = ? ORDER BY line_no", later))
                .extracting(r -> String.valueOf(r.get("cogs_estimate")))
                .containsExactly("1776.00", "348.68");
    }

    @Test
    void stockEventsOfAProductWithoutOfferNeverThrowAndLeaveNoCostEntries() {
        UUID product = UUID.randomUUID();
        Instant now = Instant.now();
        send("StockReceived", now, ("{\"warehouseId\":\"%s\",\"productId\":\"%s\",\"offerId\":\"%s\",\"batchNumber\":\"B1\","
                + "\"qty\":12,\"expiryDate\":null,\"documentId\":\"%s\",\"unitCostNet\":\"4.50\"}")
                .formatted(UUID.randomUUID(), product, product, UUID.randomUUID()));
        // a consumption without an order (no orderId) is not a sales cost
        send("StockConsumed", now, ("{\"reservationId\":\"%s\",\"movements\":[{\"offerId\":\"%s\","
                + "\"batchNumber\":\"B1\",\"qty\":2,\"unitCostNet\":\"4.50\"}],\"cogsNet\":\"9.00\"}")
                .formatted(UUID.randomUUID(), product));
        send("StockLevelLow", now, ("{\"productId\":\"%s\",\"offerId\":\"%s\",\"available\":3,\"reorderPoint\":5}")
                .formatted(product, product));
        send("CostAdjusted", now, ("{\"offerId\":\"%s\",\"batchNumber\":\"B1\",\"consumedQty\":2,"
                + "\"cogsAdjustmentNet\":\"0.20\",\"orderShares\":[]}").formatted(product));
        send("StockAdjusted", now, ("{\"documentId\":\"%s\",\"type\":\"RW\",\"lines\":[{\"offerId\":\"%s\",\"qty\":-1}]}")
                .formatted(UUID.randomUUID(), product));
        send("ProductUpserted", now, ("{\"productId\":\"%s\",\"companyId\":\"%s\",\"sku\":\"S\",\"published\":false}")
                .formatted(product, UUID.randomUUID()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM batch_cost_dim WHERE offer_id = ?", Long.class,
                product.toString())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM profit_cost_entries", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM profit_facts", Long.class)).isZero();
    }
}
