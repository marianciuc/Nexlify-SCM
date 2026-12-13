package com.marianciuc.nexifly.analytics.profit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.marianciuc.nexifly.analytics.web.Dto;

/**
 * WS-6 §5.13 / §14.2 (Review Focus 4): an order delivered by the seller's own fleet ({@code deliveryMode = SELLER})
 * brings the platform its commission only - the delivery is the seller's revenue, and the row is complete without
 * waiting for logistics cost events. Platform-carried orders are unchanged.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "nexlify.outbox.relay.enabled=false",
        "nexlify.analytics.recompute-on-startup=false"})
@Tag("integration")
class SellerDeliveryRevenueIT {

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
    static final UUID MEGA_TRADE = UUID.fromString("00000000-0000-0000-0000-000000000020");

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

    boolean send(String type, Instant at, String payload) {
        return listener.handle("""
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"%s","producer":"test",
                 "aggregateType":"Order","aggregateId":"%s","tenantId":null,"payload":%s}
                """.formatted(UUID.randomUUID(), type, at, UUID.randomUUID(), payload));
    }

    /** §14.2: 10 × 18,00 (commission 5 % = 9,00), delivery 78,48; {@code mode} null = a producer before WS-6. */
    static String submitted(UUID orderId, String mode) {
        String deliveryMode = mode == null ? "" : "\"deliveryMode\":\"" + mode + "\",";
        return """
                {"orderId":"%s","orderNumber":"ZAM/2026/12/0142","buyerCompanyId":"%s","sellerCompanyId":"%s",%s
                 "source":"CHECKOUT",
                 "lines":[{"offerId":"off-cement","productId":"mp-cement","name":"Cement CEM II 25 kg","qty":10,
                           "unitPriceNet":{"amount":"18.00","currency":"PLN"},"lineNet":{"amount":"180.00","currency":"PLN"},
                           "commissionRatePct":5,"commissionNet":{"amount":"9.00","currency":"PLN"},"priceSource":"bazowa"}],
                 "goodsNet":{"amount":"180.00","currency":"PLN"},"deliveryPriceNet":{"amount":"78.48","currency":"PLN"},
                 "commissionNet":{"amount":"9.00","currency":"PLN"},"totalGross":{"amount":"317.93","currency":"PLN"}}
                """.formatted(orderId, BUYER, MEGA_TRADE, deliveryMode);
    }

    static String planned(UUID orderId, String carrierKind) {
        return """
                {"orderId":"%s","shipmentId":"%s","kind":"ORDER","carrierKind":"%s","tripId":"%s","planningRunId":"7",
                 "allocatedCostNet":{"amount":"51.20","currency":"PLN"},"soloCostNet":{"amount":"70.10","currency":"PLN"}}
                """.formatted(orderId, UUID.randomUUID(), carrierKind, UUID.randomUUID());
    }

    Map<String, Object> revenueRow(UUID orderId) {
        return jdbc.queryForMap("""
                SELECT delivery_mode, delivery_price_net::text AS delivery, delivery_solo_cost::text AS solo,
                       delivery_alloc_cost::text AS alloc, logistics_margin::text AS margin, commission_net::text AS commission
                FROM platform_revenue_facts WHERE order_id = ?
                """, orderId);
    }

    @Test
    void sellerDeliveryIsNotPlatformRevenue() {
        UUID orderId = UUID.randomUUID();
        Instant placed = Instant.now().minus(1, ChronoUnit.DAYS);
        assertThat(send("OrderSubmitted", placed, submitted(orderId, "SELLER"))).isTrue();

        // complete right away: no ShipmentPlanned to wait for, delivery 0, logistics margin 0
        assertThat(revenueRow(orderId)).containsEntry("delivery_mode", "SELLER").containsEntry("delivery", "0.00")
                .containsEntry("solo", "0.00").containsEntry("alloc", "0.00").containsEntry("margin", "0.00")
                .containsEntry("commission", "9.00");

        // the partner fleet's own trip cost never becomes a platform logistics cost
        send("ShipmentPlanned", placed.plusSeconds(3600), planned(orderId, "PARTNER"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM profit_shipment_costs WHERE order_id = ?", Long.class,
                orderId)).isZero();
        assertThat(revenueRow(orderId)).containsEntry("alloc", "0.00").containsEntry("margin", "0.00");

        LocalDate day = LocalDate.ofInstant(placed, ZoneId.of("Europe/Warsaw"));
        Dto.PlatformRevenueReport report = profit.platform(day.minusDays(1).toString(), day.plusDays(1).toString());
        assertThat(report.deliveryNet()).isEqualTo("0.00");
        assertThat(report.commission()).isEqualTo("9.00");
        assertThat(report.revenue()).isEqualTo("9.00");
        assertThat(report.ordersWithDeliveryCost()).isEqualTo(1);
        assertThat(report.logisticsMargin()).isEqualTo("0.00");
    }

    @Test
    void platformDeliveryUnchanged() {
        UUID platformOrder = UUID.randomUUID();
        UUID legacyOrder = UUID.randomUUID();
        Instant placed = Instant.now().minus(1, ChronoUnit.DAYS);
        assertThat(send("OrderSubmitted", placed, submitted(platformOrder, "PLATFORM"))).isTrue();
        assertThat(send("OrderSubmitted", placed, submitted(legacyOrder, null))).isTrue();

        // the platform delivery is platform revenue; its cost is still awaited
        assertThat(revenueRow(platformOrder)).containsEntry("delivery_mode", "PLATFORM")
                .containsEntry("delivery", "78.48").containsEntry("solo", null).containsEntry("alloc", null);
        assertThat(revenueRow(legacyOrder)).containsEntry("delivery_mode", "PLATFORM").containsEntry("delivery", "78.48");

        assertThat(send("ShipmentPlanned", placed.plusSeconds(3600), planned(platformOrder, "PLATFORM"))).isTrue();
        assertThat(revenueRow(platformOrder)).containsEntry("solo", "70.10").containsEntry("alloc", "51.20")
                .containsEntry("margin", "27.28");
    }
}
